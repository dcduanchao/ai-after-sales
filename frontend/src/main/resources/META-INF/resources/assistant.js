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

export function createAssistant({ request, onUnauthorized }) {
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
  let markdown;
  let history = [];
  let active = null;

  const setOpen = (open, restoreFocus = true) => {
    panel.hidden = !open;
    toggle.setAttribute('aria-expanded', String(open));
    if (open) {
      messages.scrollTop = messages.scrollHeight;
      input.focus();
    } else if (restoreFocus && !toggle.hidden) {
      toggle.focus();
    }
  };
  const controls = () => {
    send.disabled = Boolean(active);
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
    if (!question || active) return;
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
    try {
      const reply = await request(question, controller.signal);
      await readEvents(reply, (type, event) => {
        if (active !== controller) return false;
        if (type === 'error') throw new Error(event.text || '智能客服暂不可用。');
        if (type === 'done') {
          turn.incomplete = false;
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
      }
    }
  });

  return {
    setEnabled(enabled) {
      const previous = active;
      active = null;
      previous?.abort();
      toggle.hidden = !enabled;
      setOpen(false, false);
      turns.replaceChildren();
      history = [];
      form.reset();
      status.textContent = DEFAULT_STATUS;
      controls();
    },
  };
}
