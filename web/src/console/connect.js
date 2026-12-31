// 飞牛版「设置 → 连接」的网页实现：连接卡片列表 + 各平台的连接面板。
// 列表一眼看出每个平台连没连上；点「管理… / 连接…」进该平台自己的面板：
// 米家账号登录（图形验证码 / 二次验证）、Home Assistant、Philips Hue、Smart Life。
import { h } from '../ui/dom.js';
import { icon } from '../ui/icons.js';
import { call, post, isNative } from '../bridge.js';
import { t } from '../i18n.js';
import { createConnections } from '../editor/connections.js';
import '../editor/editor.css';
import './connect.css';

const LOOK = {
  mijia: { icon: 'plug', tint: '#ff6900', name: '米家' },
  homeassistant: { icon: 'homeassistant', tint: '#18bcf2', name: 'Home Assistant' },
  hue: { icon: 'bulb', tint: '#c38bff', name: 'Philips Hue' },
  smartlife: { icon: 'plug', tint: '#ff7a3d', name: 'Smart Life / 涂鸦' },
  homekit: { icon: 'home', tint: '#ffb340', name: 'Apple Home' },
};
const ORDER = ['mijia', 'homeassistant', 'hue', 'smartlife', 'homekit'];
const REGIONS = [
  ['eu', t('Central Europe')], ['eu-w', t('Western Europe')], ['us', t('Western America')], ['us-e', t('Eastern America')],
  ['cn', t('China')], ['in', t('India')], ['sg', t('Singapore')],
];

export function bootConnect() {
  const app = document.getElementById('app');
  const boot = window.__HOUSE_BOOT__ || {};
  document.documentElement.classList.add('mode-connect');

  let view = 'list';
  let service = null;

  /* ---------- toast ---------- */

  const toastEl = h('div.set-toast');
  let toastTimer = 0;
  function toast(text, bad = false) {
    toastEl.textContent = text;
    toastEl.className = `set-toast on${bad ? ' bad' : ''}`;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => { toastEl.className = 'set-toast'; }, 2600);
  }

  /* ---------- the platform panels, shared with the editor's Connections ---------- */

  const links = createConnections({
    rerender: () => render(),
    toast,
    usedBy: () => new Map(),
    onOpen: (id) => openDetail(id),
  });

  const section = (title, ...nodes) => h('section.block', h('h3', title), nodes);

  async function refreshInfo() {
    await links.refreshInfo();
    render();
  }

  /* ---------- Smart Life (the same QR sign-in as the editor's panel) ---------- */

  const tuya = {
    info: boot.tuya || { configured: false, accessId: '', region: 'eu' },
    account: boot.smartLife || { connected: false, userCode: '', account: '' },
    devices: null, busy: false, error: null,
  };
  let loginTimer = 0;
  function stopLoginPolling() { clearInterval(loginTimer); loginTimer = 0; }

  async function fetchTuyaDevices() {
    tuya.busy = true; tuya.error = null;
    if (view === 'detail') render();
    try {
      tuya.devices = (await call('tuya.devices')).devices;
    } catch (e) {
      tuya.error = e.message;
      tuya.devices = null;
    }
    tuya.busy = false;
    render();
  }

  function tuyaDeviceList() {
    if (tuya.busy) return h('p.note', t('Talking to Smart Life…'));
    if (tuya.error) return h('p.note.bad', tuya.error);
    if (!tuya.devices) return null;
    if (!tuya.devices.length) return h('p.note.bad', t('Connected, but this account has no devices yet.'));
    return h('div.devices-list',
      h('h3', `${tuya.devices.length} 台设备`),
      tuya.devices.map((d) => h('div.device',
        h(`span.dot${d.online ? '.on' : ''}`),
        h('div', h('b', d.name), h('span', `${d.product || d.category || t('device')} · ${d.codes.join(', ') || t('no functions reported')}`)))));
  }

  function smartLifePanel() {
    const nodes = [];
    if (!isNative) nodes.push(h('p.note.bad', t('Connecting works inside the House Control app (this is the browser preview).')));

    const expired = tuya.account.connected && tuya.account.expired;
    if (expired) {
      nodes.push(h('div.notice.bad',
        icon('alert', 18, 2.2),
        h('div', h('b', t('Sign-in expired')),
          h('span', t('Smart Life no longer accepts this Mac’s sign-in, so lights and air conditioners can’t be switched. Show a new QR code and scan it with the Smart Life app; your floor plan and links stay as they are.')))));
    }
    if (tuya.account.connected && !expired) {
      nodes.push(section(t('Smart Life account'),
        h('div.device', h('span.dot.on'), h('div', h('b', tuya.account.account || t('Signed in')), h('span', t('User Code {code}', { code: tuya.account.userCode })))),
        h('div.fields',
          h('button.btn', { onclick: fetchTuyaDevices }, t('Refresh devices')),
          h('button.btn', { onclick: async () => {
            stopLoginPolling();
            tuya.account = await call('smartlife.signOut');
            tuya.devices = null;
            await refreshInfo();
          } }, t('Sign out'))),
        h('p.note', '在户型编辑器里把灯和空调绑到真实设备。')),
      tuyaDeviceList());
      if (!tuya.devices && !tuya.busy && !tuya.error && isNative) setTimeout(fetchTuyaDevices, 0);
    } else {
      const codeInput = h('input', { type: 'text', spellcheck: 'false' });
      codeInput.value = tuya.account.userCode || '';
      codeInput.placeholder = t('e.g. {example}', { example: 'aB12cD3' });
      const message = h('p.note');
      const qrBox = h('div.qr');
      const start = async () => {
        stopLoginPolling();
        message.className = 'note';
        message.textContent = t('Requesting a login code…');
        qrBox.replaceChildren();
        try {
          const userCode = codeInput.value.trim();
          const { token, qr } = await call('smartlife.begin', { userCode });
          qrBox.replaceChildren(h('img', { src: qr, alt: t('Smart Life login QR code'), width: 220, height: 220 }));
          message.textContent = t('Scan this code with the Smart Life app (the scan icon on the Home tab) and confirm the login. Waiting…');
          let tries = 0;
          loginTimer = setInterval(async () => {
            if (++tries > 90) { stopLoginPolling(); message.className = 'note bad'; message.textContent = t('The code expired. Press “Show QR code” again.'); return; }
            const r = await call('smartlife.poll', { token, userCode }).catch(() => null);
            if (!r?.connected) return;
            stopLoginPolling();
            tuya.account = r.info;
            await refreshInfo();
          }, 2000);
        } catch (e) {
          message.className = 'note bad';
          message.textContent = e.message;
        }
      };
      nodes.push(section('用 Smart Life App 登录',
        h('ol.steps',
          h('li', t('In the Smart Life app open Me → ⚙ Settings → Account and Security and copy the User Code at the bottom.')),
          h('li', t('Type it here and press “Show QR code”.')),
          h('li', t('Scan the code with the Smart Life app and confirm.'))),
        h('label.field', h('span', t('User Code')), codeInput),
        h('button.btn.primary.wide', { onclick: start, disabled: !isNative }, t('Show QR code')),
        qrBox, message,
        h('p.note', t('Free and needs no Tuya developer account: this is the same sign-in the Home Assistant integration uses. The session is stored only on this Mac.'))));
    }

    const idInput = h('input', { type: 'text', spellcheck: 'false' });
    idInput.value = tuya.info.accessId || '';
    idInput.placeholder = t('Access ID / Client ID');
    const secretInput = h('input', { type: 'password', autocomplete: 'off' });
    secretInput.placeholder = tuya.info.hasSecret ? `•••••••• ${t('(saved — leave empty to keep)')}` : t('Access Secret / Client Secret');
    const region = h('select', REGIONS.map(([id, label]) => h('option', { value: id }, `${label} (${id})`)));
    region.value = tuya.info.region || 'eu';
    const saveCloud = async () => {
      try {
        tuya.info = await call('tuya.save', { accessId: idInput.value, accessSecret: secretInput.value, region: region.value });
        await refreshInfo();
        if (tuya.info.configured) await fetchTuyaDevices();
      } catch (e) { toast(e.message, true); }
    };
    nodes.push(h('details.advanced', h('summary', t('Advanced: Tuya Cloud project instead')),
      h('p.note', t('Only if you already have a project on platform.tuya.com with your app account linked. The QR sign-in above takes priority when both are set.')),
      h('label.field', h('span', t('Access ID')), idInput),
      h('label.field', h('span', t('Access Secret')), secretInput),
      h('label.field', h('span', t('Data center')), region),
      h('button.btn.wide', { onclick: saveCloud, disabled: !isNative }, t('Save & fetch devices')),
      tuya.account.connected && !expired ? null : tuyaDeviceList()));
    return nodes;
  }

  /* ---------- list ---------- */

  function about(id, r, on) {
    if (id === 'mijia') {
      const who = r.account || r.name;
      return on ? `已登录${who ? ` · ${who}` : ''}` : '小米账号直接登录，不经过 Home Assistant';
    }
    if (id === 'homeassistant') return on ? (r.url || r.name || '') : '填地址和长期访问令牌，它接管的设备就都进来了';
    if (id === 'hue') return on ? `${r.host || '网桥'}${r.lights != null ? ` · ${r.lights} 盏灯` : ''}` : '同一局域网里的网桥，按一下桥上的圆钮就能配对';
    if (id === 'smartlife') return on ? '已配置开发者凭证' : '需要在涂鸦 IoT 平台申请 Access ID / Secret';
    return '网页版做不到：Apple Home 只能由 Apple 系统接入。请用 Home Assistant 的 HomeKit Controller 把配件转进来，再连 Home Assistant。';
  }

  function listPage() {
    const info = links.state.info || {};
    const rows = ORDER.map((id) => {
      const r = info[id] || {};
      const on = Boolean(r.connected);
      const hk = id === 'homekit';
      return h('div.set-device',
        h('span.set-badge', { style: { background: LOOK[id].tint } }, icon(LOOK[id].icon, 15, 2)),
        h('div.set-device-text', h('b', LOOK[id].name), h('span', about(id, r, on))),
        h(`span.set-dot${on ? '.on' : ''}`),
        h('button.set-btn.small', { type: 'button', disabled: hk, onclick: () => { if (!hk) openDetail(id); } },
          hk ? '见说明' : on ? '管理…' : '连接…'));
    });
    const content = h('div.set-content',
      h('div.set-group',
        h('div.set-group-body', rows),
        h('p.set-foot', '连接在户型编辑器里设置，那里也把每盏灯、每台空调绑到具体设备。一个家里可以同时用多个平台。')),
      h('div.set-actions',
        h('button.set-btn', { type: 'button', onclick: async () => { await refreshInfo(); toast('已刷新'); } },
          icon('rotate', 14, 2), '刷新状态'),
        h('button.set-btn.primary', { type: 'button', onclick: () => openDetail(null) }, '打开连接设置')));
    return windowShell(h('h1', '连接'), content);
  }

  /* ---------- detail ---------- */

  function detailPage() {
    const title = service ? LOOK[service].name : '连接设置';
    const targets = service ? [service] : ORDER.filter((id) => id !== 'homekit');
    const nodes = [];
    for (const id of targets) {
      const got = links.detail(id, smartLifePanel);
      if (Array.isArray(got)) nodes.push(...got); else if (got) nodes.push(got);
    }
    const content = h('div.set-content', nodes);
    const head = [
      h('button.set-back', { type: 'button', 'aria-label': '返回', onclick: () => openList() }, icon('back', 18, 2.2)),
      h('h1', title),
    ];
    return windowShell(head, content);
  }

  /* ---------- window shell ---------- */

  function windowShell(head, content) {
    return h('div.set-backdrop',
      h('div.set-window',
        h('aside.set-side',
          h('div.set-brand', '设置'),
          h('nav.set-tabs',
            h('button.set-tab.active', { type: 'button', 'data-pane': 'connect' }, icon('link', 16, 2), h('span', '连接')))),
        h('section.set-body',
          h('header.set-head', head, h('button.set-close', { type: 'button', 'aria-label': '关闭', onclick: () => post('close') }, icon('close', 16, 2.2))),
          content)));
  }

  /* ---------- navigation & render ---------- */

  function openDetail(id) { view = 'detail'; service = id; render(); }
  function openList() { view = 'list'; service = null; render(); }

  function render() {
    app.replaceChildren(view === 'detail' ? detailPage() : listPage(), toastEl);
  }

  render();
  post('ready');
  if (isNative) setTimeout(refreshInfo, 0);
}
