'use strict';

function terminalUrl(value) {
  if (typeof value !== 'string' || value.length > 16384 || /[\s\\]/.test(value)) return null;
  try {
    const url = new URL(value);
    return url.protocol === 'https:' && url.hostname && !url.username && !url.password ? url : null;
  } catch (_) { return null; }
}
function openTerminalUrl(value) {
  if (terminalUrl(value)) Relay.urlAction(value,false);
}
function resetAuth(session) {
  clearTimeout(session.scanTimer);
  session.scanTimer = null;
  session.links = [];
  session.deviceCode = '';
}
function rememberLink(session,value) {
  const url = terminalUrl(value);
  if (!url || session.links.includes(value)) return;
  if (!session.login && !/(^|\.)(openai\.com|chatgpt\.com|anthropic\.com|claude\.(ai|com))$/i.test(url.hostname)) return;
  // A second SSH packet may complete a URL previously at the end of the screen.
  session.links = session.links.filter(previous => !value.startsWith(previous));
  if (session.links.some(previous => previous.startsWith(value))) return;
  session.links.push(value);
  if (session.links.length > 4) session.links.shift();
}
function installAuth(session) {
  resetAuth(session);
  session.term.loadAddon(new WebLinksAddon.WebLinksAddon((_event,url)=>openTerminalUrl(url)));
  session.term.parser.registerOscHandler(8, payload => {
    const split = payload.indexOf(';');
    if (split >= 0) rememberLink(session,payload.slice(split+1));
    return false;
  });
}
function queueLinkScan(session) {
  if (!session.term || session.scanTimer != null) return;
  session.scanTimer = setTimeout(() => {
    session.scanTimer = null;
    if (!session.term) return;
    const buffer = session.term.buffer.active;
    let text = '';
    for (let i=Math.max(0,buffer.length-160); i<buffer.length; i++) {
      const row = buffer.getLine(i);
      if (row) text += (row.isWrapped ? '' : '\n') + row.translateToString(true);
    }
    for (const match of text.matchAll(/https:\/\/[^\s<>"'\u0000-\u001f]+/gi))
      rememberLink(session,match[0]);
    if (session.login && session.name === 'Codex') {
      const codes = text.match(/\b[A-Z0-9]{3,8}-[A-Z0-9]{3,8}\b/g);
      if (codes) session.deviceCode = codes[codes.length-1];
    }
    if (sessions[current] === session) renderAuth();
  },100);
}
let authView = '';
function renderAuth() {
  const a = sessions[current];
  const links = a.links || [];
  const signature = JSON.stringify([current,links,a.deviceCode,a.state,page]);
  if (signature === authView) return;
  authView = signature;
  const visible = page === 'console' && (a.login || links.length);
  $('authTools').hidden = !visible;
  if (!visible) return;
  const done = a.state === 'ended';
  const hints = [
    'Open the device link and enter the code shown by Codex.',
    'Open the Claude sign-in link and approve your account in the browser.'
  ];
  $('authHelp').textContent = a.login ? (done ? 'Sign-in session ended. See the terminal below.' : hints[current % 2]) : '';
  $('foundLinks').replaceChildren();
  for (const value of links.slice().reverse()) {
    const line = document.createElement('div');
    line.className = 'linkRow';
    const url = terminalUrl(value);
    const open = button('Open '+url.host+' ↗',()=>openTerminalUrl(value));
    open.title = url.origin+url.pathname;
    line.append(open,button('Copy link',()=>Relay.urlAction(value,true)));
    $('foundLinks').append(line);
  }
  $('copyDevice').hidden = !a.deviceCode || done;
  $('copyDevice').textContent = 'Copy '+(a.deviceCode || 'device code');
  $('enterCode').hidden = done || current === 2;
  if (done) { $('codeForm').hidden = true; $('authCode').value = ''; }
}
document.getElementById('copyDevice').onclick = () => {
  const code = sessions[current].deviceCode;
  if (code) Relay.copyDeviceCode(code);
};
document.getElementById('enterCode').onclick = () => {
  $('codeForm').hidden = false;
  $('authCode').focus();
};
document.getElementById('codeForm').onsubmit = event => {
  event.preventDefault();
  const code = $('authCode').value.trim();
  if (sessions[current].state !== 'running' || !code || /[\s\u0000-\u001f\u007f]/.test(code)) return;
  Relay.write(current,code+'\r');
  $('authCode').value = '';
  $('codeForm').hidden = true;
};
