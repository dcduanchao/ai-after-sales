const prefix = '/api/v1';
const $ = (id) => document.getElementById(id);
const labels = {
  SUBMITTED: ['待审批', 'pending'], REFUND_PENDING: ['审批通过 · 待退款', 'pending'],
  REFUNDED: ['已模拟退款', 'success'], REJECTED: ['审批拒绝', 'review'], REFUND_REVIEW: ['退款待核查', 'review'],
};
let profile = null;
let accessToken = null;
let generation = 0;
let caseSignature = '';
let pending = false;
let refreshing = false;
let refreshSequence = 0;
let mutationKeys = new Map();

class ApiError extends Error {
  constructor(status, body) {
    const fallback = { 401: '请重新登录', 403: '没有操作权限', 404: '未找到或无权查看该记录', 409: '状态冲突，请刷新后重试' };
    super(body?.message || fallback[status] || `请求失败（${status}）`);
    this.status = status;
  }
}
async function api(path, options = {}) {
  const response = await fetch(prefix + path, {
    credentials: 'omit',
    cache: 'no-store',
    ...options,
    headers: {
      Accept: 'application/json',
      ...(accessToken && path !== '/auth/login' ? { Authorization: `Bearer ${accessToken}` } : {}),
      ...options.headers,
    },
  });
  const body = response.headers.get('Content-Type')?.includes('json')
    ? await response.json().catch(() => null) : null;
  if (!response.ok) throw new ApiError(response.status, body);
  return body;
}
async function write(path, { json, headers = {} }) {
  return api(path, {
    method: 'POST', headers: { 'Content-Type': 'application/json', ...headers }, body: JSON.stringify(json),
  });
}
function notice(value, error = false) {
  $('notice').textContent = value;
  $('notice').classList.toggle('error', error);
  $('notice').hidden = !value;
}
function setProfile(next) {
  if (!next) accessToken = null;
  profile = next;
  generation++;
  caseSignature = '';
  pending = false;
  refreshing = false;
  mutationKeys = new Map();
  $('login-panel').hidden = Boolean(next);
  $('logout').hidden = !next;
  $('identity').hidden = !next;
  $('customer-panel').hidden = !next?.roles.includes('CUSTOMER');
  $('assistant-panel').hidden = !next?.roles.includes('CUSTOMER');
  $('assistant-messages').replaceChildren();
  $('assistant-form').reset();
  $('staff-panel').hidden = !next?.roles.includes('STAFF');
  $('identity').textContent = !next ? '' :
    `已登录：${next.username} · ${next.roles.map((role) => role === 'CUSTOMER' ? '客户' : role === 'STAFF' ? '客服' : role).join(' / ')}`;
  for (const container of ['order-result', 'customer-cases', 'staff-cases']) $(container).replaceChildren();
  $('apply-form').reset();
  $('apply-form').hidden = true;
}
function reportError(error) {
  if (error.status === 401 && profile) setProfile(null);
  notice(error.status ? error.message : '请求未完成，请检查连接后重试。', true);
}
async function withButton(button, action) {
  if (!button || button.disabled) return;
  button.disabled = true;
  const current = generation;
  try {
    await action(current);
  } catch (error) {
    if (current === generation) reportError(error);
  } finally {
    button.disabled = false;
  }
}
function el(tag, value, className) {
  const element = document.createElement(tag);
  if (value != null) element.textContent = value;
  if (className) element.className = className;
  return element;
}
function money(minor, currency) {
  if (currency === 'CNY' && Number.isSafeInteger(minor)) {
    return new Intl.NumberFormat('zh-CN', { style: 'currency', currency }).format(minor / 100);
  }
  return `${minor} ${currency}（最小货币单位）`;
}
function renderOrder(order) {
  const box = $('order-result');
  const app = $('apply-form');
  app.reset();
  const choice = app.elements.namedItem('orderItemId');
  box.replaceChildren(el('p', `订单：${order.orderNo}（ID ${order.id}）`));
  choice.replaceChildren();
  for (const item of order.items) {
    const signed = item.signedAt ? `签收时间 ${new Date(item.signedAt).toLocaleString('zh-CN')}` : '尚未签收';
    const display = `${item.productName} · ${money(item.paidMinor, item.currency)} · ${signed}`;
    const option = el('option', display);
    option.value = item.id;
    choice.append(option);
  }
  app.hidden = order.items.length === 0;
  if (app.hidden) box.append(el('p', '订单没有商品明细。', 'muted'));
}
function decisionForm(record) {
  const form = el('form');
  const label = el('label', '拒绝原因（拒绝时必填）');
  const reason = el('input');
  reason.name = 'reason';
  reason.maxLength = 500;
  label.append(reason);
  const actions = el('div', null, 'bar');
  for (const [decision, text] of [['APPROVE', '批准模拟退款'], ['REJECT', '拒绝工单']]) {
    const button = el('button', text, decision === 'REJECT' ? 'secondary' : '');
    button.type = 'submit';
    button.value = decision;
    actions.append(button);
  }
  form.append(label, actions);
  form.addEventListener('submit', (event) => {
    event.preventDefault();
    const button = event.submitter;
    if (!button) return;
    const decision = button.value;
    const description = reason.value.trim();
    if (decision === 'REJECT' && !description) {
      notice('请输入拒绝原因。', true);
      reason.focus();
      return;
    }
    for (const other of actions.children) if (other !== button) other.disabled = true;
    void withButton(button, async (current) => {
      try {
        const result = await write(`/staff/after-sales/${encodeURIComponent(record.id)}/decision`, {
          json: { decision, expectedVersion: record.version, ...(description && decision === 'REJECT' ? { reason: description } : {}) },
        });
        if (current !== generation) return;
        notice(`工单 #${result.id}：${labels[result.status]?.[0] ?? result.status}。`);
        await refresh();
      } catch (error) {
        if (error.status === 409 && current === generation) await refresh().catch(() => {});
        throw error;
      } finally {
        for (const other of actions.children) if (other !== button) other.disabled = false;
      }
    });
  });
  return form;
}
function renderCases(container, cases, staff) {
  container.replaceChildren();
  if (!cases.length) {
    container.append(el('p', staff ? '本店暂无工单。' : '你还没有售后工单。', 'muted'));
    return;
  }
  for (const record of cases) {
    const card = el('article', null, 'case-card');
    const head = el('div', null, 'bar');
    const [status, style] = labels[record.status] ?? [record.status, ''];
    head.append(el('h3', `工单 #${record.id}`), el('span', status, `badge ${style}`));
    card.append(head, el('p', `明细 #${record.orderItemId} · ${money(record.amountMinor, record.currency)}`, 'muted'));
    if (record.refundNo) card.append(el('p', `退款业务号：${record.refundNo}`, 'muted'));
    if (record.status === 'REJECTED' && (record.reason || record.decisionReason)) {
      card.append(el('p', `拒绝原因：${record.decisionReason ?? record.reason}`, 'muted'));
    }
    if (staff && record.status === 'SUBMITTED') card.append(decisionForm(record));
    container.append(card);
  }
}
async function refresh(automatic = false) {
  if (!profile) return;
  if (automatic && (refreshing || $('staff-cases').contains(document.activeElement))) return;
  const current = generation;
  const sequence = ++refreshSequence;
  refreshing = true;
  try {
    const staff = profile.roles.includes('STAFF');
    const customer = profile.roles.includes('CUSTOMER');
    const [customerCases, staffCases] = await Promise.all([
      customer ? api('/after-sales') : [],
      staff ? api('/staff/after-sales') : [],
    ]);
    if (current !== generation || sequence !== refreshSequence) return;
    pending = [...customerCases, ...staffCases].some((item) => item.status === 'REFUND_PENDING');
    const nextSignature = JSON.stringify([customerCases, staffCases]);
    if (nextSignature === caseSignature) return;
    caseSignature = nextSignature;
    if (customer) renderCases($('customer-cases'), customerCases, false);
    if (staff) renderCases($('staff-cases'), staffCases, true);
  } finally {
    if (current === generation && sequence === refreshSequence) refreshing = false;
  }
}

$('login-form').addEventListener('submit', (event) => {
  event.preventDefault();
  const form = event.currentTarget;
  void withButton(event.submitter ?? form.querySelector('button[type=submit]'), async (current) => {
    const account = await write('/auth/login', { json: Object.fromEntries(new FormData(form)) });
    if (current !== generation) return;
    form.reset();
    accessToken = account.accessToken;
    setProfile({ username: account.username, roles: account.roles });
    notice('登录成功。');
    await refresh().catch(reportError);
  });
});
$('logout').addEventListener('click', () => {
  setProfile(null);
  notice('已退出。');
});
$('assistant-form').addEventListener('submit', (event) => {
  event.preventDefault();
  const form = event.currentTarget;
  const input = form.elements.namedItem('message');
  const message = input.value.trim();
  if (!message) return;
  void withButton(event.submitter ?? form.querySelector('button[type=submit]'), async (current) => {
    const messages = $('assistant-messages');
    const pair = el('article', null, 'case-card');
    pair.append(el('p', `你：${message}`));
    const answer = el('p', '客服正在查询…', 'assistant-answer');
    pair.append(answer);
    messages.append(pair);
    if (messages.children.length > 10) messages.firstElementChild.remove();
    input.value = '';
    try {
      const response = await write('/assistant/chat', { json: { message } });
      if (current === generation) answer.textContent = `客服：${response.answer}`;
    } catch (error) {
      if (current !== generation) return;
      if (error.status === 401) throw error;
      answer.textContent = error.status ? error.message : '连接中断，请稍后重试。';
      if (!input.value) input.value = message;
    }
  });
});
$('order-form').addEventListener('submit', (event) => {
  event.preventDefault();
  const form = event.currentTarget;
  const id = new FormData(form).get('orderId');
  $('order-result').replaceChildren();
  $('apply-form').hidden = true;
  void withButton(event.submitter ?? form.querySelector('button[type=submit]'), async (current) => {
    const order = await api(`/orders/${encodeURIComponent(id)}`);
    if (current !== generation) return;
    notice('');
    renderOrder(order);
  });
});
$('apply-form').addEventListener('submit', (event) => {
  event.preventDefault();
  const form = event.currentTarget;
  const data = new FormData(form);
  const id = Number(data.get('orderItemId'));
  if (!Number.isSafeInteger(id) || id <= 0) {
    notice('请选择有效的商品明细。', true);
    return;
  }
  const payload = { orderItemId: id, reasonCode: data.get('reasonCode'), remark: String(data.get('remark')).trim() };
  const fingerprint = JSON.stringify(payload);
  if (!mutationKeys.has(fingerprint)) mutationKeys.set(fingerprint, crypto.randomUUID());
  void withButton(event.submitter ?? form.querySelector('button[type=submit]'), async (current) => {
    const result = await write('/after-sales', { json: payload, headers: {
      'Idempotency-Key': mutationKeys.get(fingerprint),
    } });
    if (current !== generation) return;
    mutationKeys.delete(fingerprint);
    notice(`已提交工单 #${result.id}，等待客服审批。`);
    $('apply-form').hidden = true;
    await refresh();
  });
});
for (const id of ['refresh-customer', 'refresh-staff']) {
  $(id).addEventListener('click', (event) => void withButton(event.currentTarget, () => refresh()));
}
setInterval(() => {
  if (profile && pending && !document.hidden) {
    const current = generation;
    void refresh(true).catch((error) => { if (current === generation && error.status === 401) reportError(error); });
  }
}, 2500);
setProfile(null);
