const node = (tag, text) => {
  const value = document.createElement(tag);
  value.textContent = text;
  return value;
};

export function createStaffChat({ api, write, onUnauthorized }) {
  const queue = document.getElementById('staff-chat-queue');
  const active = document.getElementById('staff-chat-active');
  const log = document.getElementById('staff-chat-log');
  const form = document.getElementById('staff-chat-form');
  const resolve = document.getElementById('staff-chat-resolve');
  const status = document.getElementById('staff-chat-status');
  let selected = null;
  let timer;
  let epoch = 0;
  let enabled = false;
  let busy = false;
  const endpoint = (row) => `/staff/conversations/${row.id}/${encodeURIComponent(row.handoffKey)}`;

  const error = (problem) => {
    if (problem.status === 401) onUnauthorized(problem);
    else status.textContent = problem.message || '人工客服会话暂不可用。';
  };
  const refresh = async () => {
    if (!enabled || busy) return;
    const version = epoch;
    try {
      const rows = await api('/staff/conversations');
      if (!enabled || version !== epoch || busy) return;
      queue.replaceChildren();
      if (!rows.length) queue.append(node('p', '暂无待接管或由你负责的会话。'));
      for (const row of rows) {
        const button = node('button', `${row.assignedToMe ? '查看' : '接管'} #${row.id} · ${row.storeName}`);
        button.type = 'button';
        button.addEventListener('click', () => run(async () => {
          if (!row.assignedToMe) await write(endpoint(row) + '/claim', { json: {} });
          if (enabled && version === epoch) {
            selected = row;
            form.reset();
            log.replaceChildren();
          }
        }));
        queue.append(button);
      }
      if (!selected || !rows.some((row) => row.handoffKey === selected.handoffKey)) {
        selected = null;
        active.hidden = true;
        return;
      }
      const target = selected;
      const history = await api(endpoint(target));
      if (!enabled || version !== epoch || target !== selected || busy) return;
      active.hidden = false;
      log.replaceChildren(...history.messages.map((message) => {
        const item = node('p', `${message.speaker === 'STAFF' ? '客服' : '客户'}：${message.content}`);
        item.className = 'assistant-saved-text';
        return item;
      }));
    } catch (problem) {
      if (!enabled || version !== epoch) return;
      if (problem.status === 404 || problem.status === 409) {
        selected = null;
        active.hidden = true;
      } else error(problem);
    }
  };
  async function run(action) {
    if (!enabled || busy) return;
    const version = epoch;
    busy = true;
    status.textContent = '';
    try {
      await action();
    } catch (problem) {
      if (enabled && version === epoch) error(problem);
    } finally {
      if (version === epoch) {
        busy = false;
        void refresh();
      }
    }
  }

  form.addEventListener('submit', (event) => {
    event.preventDefault();
    const row = selected;
    const message = form.elements.message.value.trim();
    if (!row || !message) return;
    const version = epoch;
    void run(async () => {
      await write(endpoint(row) + '/messages', { json: { handoffKey: row.handoffKey, message } });
      if (enabled && version === epoch && row === selected) form.reset();
    });
  });
  resolve.addEventListener('click', () => {
    if (!selected) return;
    const row = selected;
    const version = epoch;
    void run(async () => {
      await write(endpoint(row) + '/resolve', { json: {} });
      if (enabled && version === epoch && row === selected) selected = null;
    });
  });
  return {
    setEnabled(on) {
      epoch++;
      enabled = on;
      busy = false;
      selected = null;
      clearInterval(timer);
      queue.replaceChildren();
      log.replaceChildren();
      form.reset();
      active.hidden = true;
      status.textContent = '';
      if (on) {
        void refresh();
        timer = setInterval(refresh, 3000);
      }
    },
  };
}
