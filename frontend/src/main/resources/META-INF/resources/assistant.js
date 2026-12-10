const DEFAULT_STATUS = '请勿发送密码、验证码或支付信息。';
const MAX_TURNS = 30;
const byId = (id) => document.getElementById(id);

async function readEvents(response, handle) {
  if (!response.body || !response.headers.get('content-type')?.includes('text/event-stream')) {
    throw new Error('服务没有返回流式回复，请重启后端后重试。');
  }
  const reader = response.body.getReader();
  const decoder = new TextDecoder();
  let buffer = '';
  try {
    while (true) {
      const { value, done } = await reader.read();
      buffer += done ? decoder.decode() : decoder.decode(value, { stream: true });
      let separator = buffer.match(/\r?\n\r?\n/);
      while (separator) {
        const frame = buffer.slice(0, separator.index);
        buffer = buffer.slice(separator.index + separator[0].length);
        const rows = frame.split(/\r?\n/);
        const type = rows.find((row) => row.startsWith('event:'))?.slice(6).trim();
        const data = rows.filter((row) => row.startsWith('data:')).map((row) => row.slice(5).trimStart());
        if (data.length && handle(type, JSON.parse(data.join('\n'))) === false) return;
        separator = buffer.match(/\r?\n\r?\n/);
      }
      if (done) throw new Error('回复中断，请重试。');
    }
  } finally {
    await reader.cancel().catch(() => {});
    reader.releaseLock();
  }
}

function createMarkdown() {
  if (typeof window.markdownit !== 'function') return null;
  const markdown = window.markdownit({ html: false, linkify: false, breaks: true });
  // Never load images from model replies. Only link to HTTPS URLs after a user click.
  markdown.disable('image');
  markdown.validateLink = (url) => /^https:\/\//i.test(url);
  const renderLink = markdown.renderer.rules.link_open;
  markdown.renderer.rules.link_open = (tokens, i, opts, env, self) => {
    tokens[i].attrSet('rel', 'noopener noreferrer');
    tokens[i].attrSet('target', '_blank');
    return renderLink ? renderLink(tokens, i, opts, env, self) : self.renderToken(tokens, i, opts);
  };
  return markdown;
}

export function createAssistant({ request, confirmRefund, formatMoney, onUnauthorized, api, write }) {
  const toggle = byId('assistant-toggle');
  const panel = byId('assistant-panel');
  const close = byId('assistant-close');
  const form = byId('assistant-form');
  const input = byId('assistant-input');
  const turns = byId('assistant-turns');
  const messages = byId('assistant-messages');
  const status = byId('assistant-status');
  const send = byId('assistant-send');
  const stop = byId('assistant-stop');
  const download = byId('assistant-export');
  const modeLabel = byId('assistant-mode');
  const policyOpen = byId('assistant-policy-open');
  const policyForm = byId('assistant-policy-form');
  const handoffOpen = byId('assistant-handoff-open');
  const handoffForm = byId('assistant-handoff-form');
  const resume = byId('assistant-resume');
  const saved = byId('assistant-history');
  const savedLog = byId('assistant-history-log');
  const more = byId('assistant-history-more');
  const humanLog = byId('assistant-human-log');
  const roomPath = '/assistant/conversation';
  let markdown;
  let history = [];
  let active = null;
  let enabled = false;
  let handoffKey = null;
  let mode = 'AI';
  let operating = false;
  let epoch = 0;
  let timer;
  let seq = 0;
  let before = null;
  let pagingStarted = false;
  let serverHistory = new Map();
  let humanSignature = '';

  const setOpen = (open, restoreFocus = true) => {
    panel.hidden = !open;
    toggle.setAttribute('aria-expanded', String(open));
    if (open) {
      void refreshHistory();
      messages.scrollTop = messages.scrollHeight;
      input.focus();
    } else if (restoreFocus && !toggle.hidden) {
      toggle.focus();
    }
  };
  const controls = () => {
    send.disabled = Boolean(active) || operating;
    handoffOpen.disabled = Boolean(active) || operating;
    policyOpen.disabled = Boolean(active) || operating;
    policyForm.querySelector('button[type=submit]').disabled = Boolean(active) || operating;
    resume.disabled = operating;
    stop.hidden = !active;
    download.disabled = !history.some((turn) => turn.answer);
  };
  const textNode = (tag, value, className) => {
    const node = document.createElement(tag);
    node.textContent = value;
    if (className) node.className = className;
    return node;
  };
  const render = (turn, node) => {
    const nearBottom = messages.scrollHeight - messages.scrollTop - messages.clientHeight < 70;
    markdown ??= createMarkdown();
    if (markdown && turn.answer) node.innerHTML = markdown.render(turn.answer);
    else node.textContent = turn.answer || '正在查询…';
    if (nearBottom) messages.scrollTop = messages.scrollHeight;
  };

  const messageNode = (message) => {
    const line = document.createElement('div');
    line.className = 'assistant-saved-message';
    line.append(textNode('strong', ({ USER: '你', AI: '智能客服', STAFF: '人工客服' })[message.speaker] || '消息'));
    const body = textNode('div', message.content, message.speaker === 'AI' ? 'assistant-answer' : 'assistant-saved-text');
    if (message.speaker === 'AI') {
      markdown ??= createMarkdown();
      if (markdown) body.innerHTML = markdown.render(message.content);
    }
    line.append(body);
    return line;
  };
  const addSaved = (entries, next, older) => {
    for (const entry of entries) serverHistory.set(entry.id, entry);
    if (older || !pagingStarted) before = next ?? null;
    saved.hidden = serverHistory.size === 0;
    more.hidden = !before;
    if (saved.open) {
      savedLog.replaceChildren(...Array.from(serverHistory.values()).sort((a, b) => a.id - b.id).map(messageNode));
    }
  };
  saved.addEventListener('toggle', () => { if (saved.open) addSaved([], before, false); });
  const displayError = (error) => {
    if (error.status === 401) return onUnauthorized(error);
    status.textContent = error.message || '会话暂不可用，请重试。';
  };
  const refreshHistory = async (cursor) => {
    if (!enabled || panel.hidden || active || operating) return;
    if (cursor) pagingStarted = true;
    const version = epoch;
    const requestId = cursor ? null : ++seq;
    try {
      const data = await api(roomPath + (cursor ? `?before=${encodeURIComponent(cursor)}` : ''));
      if (!enabled || epoch !== version || (requestId !== null && requestId !== seq)) return;
      addSaved(data.messages, data.before, Boolean(cursor));
      if (cursor) return;
      const changed = mode !== data.mode || handoffKey !== data.handoffKey;
      mode = data.mode;
      handoffKey = data.handoffKey;
      modeLabel.textContent = ({ AI: '智能客服', WAITING: '等待人工接管（AI 已暂停）', HUMAN: '人工服务中（AI 已暂停）' })[mode];
      handoffOpen.hidden = mode !== 'AI';
      policyOpen.hidden = mode !== 'AI';
      resume.hidden = mode === 'AI';
      if (mode !== 'AI') handoffForm.hidden = policyForm.hidden = true;
      turns.hidden = mode !== 'AI';
      humanLog.hidden = mode === 'AI';
      const lines = mode === 'AI' ? [] : data.messages.filter((entry) => entry.handoffKey === handoffKey);
      const signature = lines.map((entry) => entry.id).join(',');
      if (changed || signature !== humanSignature) {
        humanSignature = signature;
        humanLog.replaceChildren(...lines.map(messageNode));
        if (mode !== 'AI') messages.scrollTop = messages.scrollHeight;
      }
    } catch (error) {
      if (enabled && version === epoch && (requestId === null || requestId === seq)) displayError(error);
    }
  };
  const runHuman = async (action) => {
    if (operating || active || !enabled) return;
    const version = epoch;
    operating = true;
    ++seq;
    controls();
    try {
      await action(version);
    } catch (error) {
      if (epoch === version) displayError(error);
    } finally {
      if (epoch === version) {
        operating = false;
        controls();
        await refreshHistory();
      }
    }
  };
  more.addEventListener('click', () => { if (before) void refreshHistory(before); });
  const chooseStore = async (target, bodyField, emptyText, version) => {
    const stores = await api(roomPath + '/stores');
    if (epoch !== version) return false;
    if (!stores.length) {
      status.textContent = emptyText;
      return false;
    }
    const options = stores.map((store) => {
      const option = textNode('option', store.name);
      option.value = store.id;
      return option;
    });
    target.elements.storeId.replaceChildren(...options);
    target.hidden = false;
    target.elements[bodyField].focus();
    return true;
  };
  policyOpen.addEventListener('click', () => void runHuman(async (version) => {
    if (await chooseStore(policyForm, 'question', '目前没有下过单的店铺可以查询政策。', version)) {
      handoffForm.hidden = true;
    }
  }));
  policyForm.querySelector('[data-cancel]').addEventListener('click', () => { policyForm.hidden = true; });
  policyForm.addEventListener('submit', (event) => {
    event.preventDefault();
    const question = policyForm.elements.question.value.trim();
    const storeId = Number(policyForm.elements.storeId.value);
    if (!question || !storeId || mode !== 'AI') return;
    void runHuman(async (version) => {
      const result = await write('/assistant/policies/ask', { json: { storeId, question } });
      if (epoch !== version) return;
      policyForm.reset();
      policyForm.hidden = true;
      if (result.outcome !== 'ANSWERED') {
        status.textContent = result.answer;
        return;
      }
      const sources = result.citations.map((c) =>
        `${c.storeName} · ${c.title} · ${c.version} · ${c.section} · 生效 ${c.effectiveFrom}`);
      const pair = document.createElement('article');
      pair.className = 'assistant-turn';
      const response = textNode('div', result.answer, 'assistant-saved-text');
      pair.append(textNode('p', question, 'assistant-question'), response);
      result.citations.forEach((citation, index) => {
        const detail = document.createElement('details');
        detail.append(textNode('summary', `来源：${sources[index]}`), textNode('p', citation.excerpt));
        pair.append(detail);
      });
      history.push({ question, answer: result.answer + '\n\n来源：\n\n' + sources.join('\n\n'), incomplete: false });
      turns.append(pair);
      if (history.length > MAX_TURNS) {
        history.shift();
        turns.firstElementChild.remove();
      }
      saved.open = false;
      status.textContent = '已查询当前店铺政策。';
      messages.scrollTop = messages.scrollHeight;
    });
  });
  handoffOpen.addEventListener('click', () => void runHuman(async (version) => {
    if (await chooseStore(handoffForm, 'message', '目前没有下过单的店铺可以转人工。', version)) {
      policyForm.hidden = true;
    }
  }));
  handoffForm.querySelector('[data-cancel]').addEventListener('click', () => { handoffForm.hidden = true; });
  handoffForm.addEventListener('submit', (event) => {
    event.preventDefault();
    const message = handoffForm.elements.message.value.trim();
    if (!message) return;
    void runHuman(async (version) => {
      await write(roomPath + '/handoff', { json: { storeId: Number(handoffForm.elements.storeId.value), message } });
      if (epoch !== version) return;
      handoffForm.reset();
      handoffForm.hidden = true;
      saved.open = false;
      status.textContent = '已提交给人工客服。';
    });
  });
  resume.addEventListener('click', () => void runHuman(async (version) => {
    await write(roomPath + '/resume', { json: { handoffKey } });
    if (epoch === version) status.textContent = '已返回智能客服。';
  }));

  const renderRefundConfirmation = (pair, draft) => {
    const card = document.createElement('form');
    card.className = 'assistant-refund-card';
    const heading = textNode('strong', '核对退款申请');
    const product = textNode('p', `${draft.productName} · 明细 #${draft.orderItemId}`);
    const amount = textNode('p', `申请金额：${formatMoney(draft.amountMinor, draft.currency)}`);
    const reasonLabel = textNode('label', '退款原因');
    const reasons = document.createElement('select');
    reasons.required = true;
    const placeholder = textNode('option', '请选择');
    placeholder.value = '';
    reasons.append(placeholder);
    for (const option of draft.reasons) {
      const node = textNode('option', option.label);
      node.value = option.code;
      reasons.append(node);
    }
    reasons.value = draft.suggestedReason || '';
    reasonLabel.append(reasons);

    const remarkLabel = textNode('label', '备注（可选）');
    const remark = document.createElement('textarea');
    remark.maxLength = 1000;
    remark.rows = 2;
    remark.value = draft.suggestedRemark || '';
    remarkLabel.append(remark);
    const hint = textNode('small', '');
    const updateHint = () => {
      hint.textContent = draft.reasons.find((reason) => reason.code === reasons.value)?.suggestion
        || '请选择实际原因。不要提供密码、验证码或支付信息。';
    };
    reasons.addEventListener('change', updateHint);
    updateHint();

    const actions = document.createElement('div');
    actions.className = 'assistant-actions';
    const confirm = textNode('button', '确认提交退款申请');
    confirm.type = 'submit';
    const cancel = textNode('button', '暂不申请', 'assistant-secondary');
    cancel.type = 'button';
    const outcome = textNode('p', '确认后只创建待审批工单，不会立即退款。');
    outcome.setAttribute('role', 'status');
    actions.append(confirm, cancel);
    card.append(heading, product, amount, reasonLabel, remarkLabel, hint, actions, outcome);
    pair.append(card);
    messages.scrollTop = messages.scrollHeight;

    cancel.addEventListener('click', () => {
      card.replaceChildren(heading, textNode('p', '已取消，未提交退款申请。'));
    });
    card.addEventListener('submit', async (event) => {
      event.preventDefault();
      if (confirm.disabled || !reasons.value) return;
      const submission = { confirmationToken: draft.confirmationToken, reasonCode: reasons.value, remark: remark.value.trim() };
      confirm.disabled = cancel.disabled = reasons.disabled = remark.disabled = true;
      outcome.textContent = '正在提交…';
      try {
        const result = await confirmRefund(submission);
        if (!card.isConnected) return;
        card.replaceChildren(heading, textNode('p', `工单 #${result.id} 已提交，等待人工审批。`));
      } catch (error) {
        if (!card.isConnected) return;
        if (error.status === 401) return onUnauthorized(error);
        outcome.textContent = error.status ? error.message : '未收到提交结果。可点击重试，不会重复创建。';
        if ([404, 409, 422].includes(error.status)) {
          cancel.disabled = false;
          cancel.textContent = '关闭';
        } else {
          // A lost response can be retried with the very same signed token and payload.
          confirm.disabled = false;
          if (error.status === 400) reasons.disabled = remark.disabled = false;
        }
      }
    });
  };

  toggle.addEventListener('click', () => setOpen(panel.hidden));
  close.addEventListener('click', () => setOpen(false));
  panel.addEventListener('keydown', (event) => {
    if (event.key === 'Escape') {
      event.preventDefault();
      setOpen(false);
    }
  });
  panel.querySelectorAll('[data-example]').forEach((button) => button.addEventListener('click', () => {
    input.value = button.dataset.example;
    input.focus();
  }));
  input.addEventListener('keydown', (event) => {
    if (event.key === 'Enter' && !event.shiftKey && !event.isComposing && event.keyCode !== 229) {
      event.preventDefault();
      if (!active) form.requestSubmit(send);
    }
  });
  stop.addEventListener('click', () => active?.abort());
  download.addEventListener('click', () => {
    const prefix = '# 售后客服聊天记录\n\n';
    const transcript = history.map(({ question, answer, incomplete }) => [
      '## 你', '', question, '', '## 智能客服', '', answer || '（无回复）',
      incomplete ? '\n（回复未完成）' : '',
    ].join('\n')).join('\n\n---\n\n');
    const url = URL.createObjectURL(new Blob([prefix, transcript], { type: 'text/markdown;charset=utf-8' }));
    const link = document.createElement('a');
    link.href = url;
    link.download = `售后客服-${new Date().toISOString().slice(0, 10)}.md`;
    link.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  });

  form.addEventListener('submit', async (event) => {
    event.preventDefault();
    const question = input.value.trim();
    if (!question || active || operating) return;
    saved.open = false;
    if (mode !== 'AI') {
      const key = handoffKey;
      await runHuman(async (version) => {
        await write(roomPath + '/messages', { json: { handoffKey: key, message: question } });
        if (epoch === version && input.value.trim() === question) input.value = '';
      });
      return;
    }
    ++seq;
    const controller = new AbortController();
    active = controller;
    const turn = { question, answer: '', incomplete: true };
    history.push(turn);
    const pair = document.createElement('article');
    pair.className = 'assistant-turn';
    const response = textNode('div', '正在查询…', 'assistant-answer');
    pair.append(textNode('p', question, 'assistant-question'), response);
    turns.append(pair);
    if (history.length > MAX_TURNS) {
      history.shift();
      turns.firstElementChild.remove();
    }
    input.value = '';
    messages.scrollTop = messages.scrollHeight;
    status.textContent = '正在查询…';
    controls();
    let frame = 0;
    let refundDraft = null;
    try {
      const reply = await request(question, controller.signal);
      await readEvents(reply, (type, event) => {
        if (active !== controller) return false;
        if (type === 'error') throw new Error(event.text || '智能客服暂不可用。');
        if (type === 'refund_confirmation') refundDraft = event.draft;
        if (type === 'done') {
          turn.incomplete = false;
          if (refundDraft) {
            if (!turn.answer) turn.answer = '请核对下方的退款申请。';
            renderRefundConfirmation(pair, refundDraft);
          }
          return false;
        }
        if (type === 'reset') turn.answer = '';
        if (type === 'delta') turn.answer += event.text ?? '';
        if (type === 'delta' || type === 'reset') {
          status.textContent = turn.answer ? '正在回复…' : '正在核实…';
          if (!frame) frame = requestAnimationFrame(() => {
            frame = 0;
            if (active === controller) render(turn, response);
          });
        }
        return true;
      });
      if (active === controller) status.textContent = DEFAULT_STATUS;
    } catch (error) {
      if (active !== controller) return;
      if (error.status === 401) {
        onUnauthorized(error);
        return;
      }
      status.textContent = controller.signal.aborted ? '已停止回复。' : (error.message || '回复失败，请重试。');
      if (!controller.signal.aborted && !input.value) input.value = question;
    } finally {
      if (frame) cancelAnimationFrame(frame);
      if (active === controller) {
        render(turn, response);
        if (!turn.answer && turn.incomplete) response.textContent = status.textContent;
        active = null;
        controls();
        void refreshHistory();
      }
    }
  });

  return {
    setEnabled(on) {
      enabled = on;
      epoch++;
      ++seq;
      clearInterval(timer);
      mode = 'AI';
      handoffKey = null;
      operating = false;
      before = null;
      pagingStarted = false;
      humanSignature = '';
      serverHistory = new Map();
      saved.open = true;
      saved.hidden = true;
      savedLog.replaceChildren();
      humanLog.replaceChildren();
      humanLog.hidden = true;
      turns.hidden = false;
      handoffForm.hidden = true;
      handoffForm.reset();
      policyForm.hidden = true;
      policyForm.reset();
      policyOpen.hidden = false;
      handoffOpen.hidden = false;
      resume.hidden = true;
      modeLabel.textContent = '智能客服';
      const previous = active;
      active = null;
      previous?.abort();
      toggle.hidden = !enabled;
      if (enabled) timer = setInterval(() => { void refreshHistory(); }, 3000);
      setOpen(false, false);
      turns.replaceChildren();
      history = [];
      form.reset();
      status.textContent = DEFAULT_STATUS;
      controls();
    },
  };
}
