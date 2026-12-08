'use strict';
const $ = id => document.getElementById(id);
const agents = [
  {name:'Codex', company:'OpenAI', glyph:'>_'},
  {name:'Claude Code', company:'Anthropic', glyph:'✳'},
];
const sessions = agents.concat(agents.map(a => ({name:a.name, state:'idle', login:true})));
let online = false, current = 0, pending = null, page = 'home', connecting = false;
let profile = JSON.parse(Relay.settings());
function show(name) {
  page = name;
  for (const id of ['home','setup','phone','console','team','projects','roster']) $(id).hidden = id !== name;
  window.scrollTo(0,0);
  if (name === 'team') refreshChat(true);
}
function button(label, fn) {
  const b = document.createElement('button');
  b.textContent = label;
  b.onclick = fn;
  return b;
}
agents.forEach((a,i) => {
  a.state = 'idle';
  a.card = button('', () => openAgent(i));
  a.card.className = 'agent';
  a.card.innerHTML = '<span class="glyph g'+i+'" aria-hidden="true">'+a.glyph+'</span><span><span class="agentname">'+a.name+'</span><span class="meta"></span></span><span class="arrow" aria-hidden="true">↗</span>';
  const row = document.createElement('div');
  row.className = 'agentRow';
  const sign = button('Sign in', () => openAgent(i+2));
  row.append(a.card,sign);
  $('agents').append(row);
  a.tab = button(a.name, () => openAgent(i));
  $('tabs').append(a.tab);
});
function draw() {
  $('status').textContent = online ? 'Connected' : 'Offline';
  document.querySelector('.status').classList.toggle('online', online);
  $('projectName').textContent = profile.path ? profile.path.split('/').filter(Boolean).pop() || '/' : 'Code on this phone';
  $('projectDetail').textContent = profile.local ? 'On this phone · ~/relay-project' : profile.host ? profile.user+'@'+profile.host+' · '+profile.path : 'Run Codex and Claude Code in a project stored on Android.';
  if (online && typeof projectConfig !== 'undefined' && projectConfig.repos?.length) {
    $('projectName').textContent = projectConfig.repos[0].split('/').pop();
    $('projectDetail').textContent = projectConfig.repos.length+' repositories · '+projectConfig.repos[0];
  }
  $('manage').textContent = online ? 'Disconnect' : prefersPhone() ? 'Use this phone ↗' : 'Connect host ↗';
  $('otherWorkspace').hidden = online;
  $('otherWorkspace').textContent = prefersPhone() ? 'Remote host' : 'This phone';
  $('count').textContent = agents.filter(a=>a.state === 'running').length+' running';
  agents.forEach((a,i) => {
    a.card.querySelector('.meta').textContent = a.company + (a.state === 'running' ? ' · Running' : '');
    a.tab.classList.toggle('selected',current % 2 === i);
  });
  $('agentTitle').textContent = sessions[current].name + (sessions[current].login ? ' sign-in' : '');
  renderAuth();
  $('relaunch').hidden = sessions[current].state !== 'ended';
}
function prefersPhone() { return !profile.host || profile.local === true; }
function setup(id, local = prefersPhone()) {
  if (local) {
    pending = id;
    $('localUser').value = profile.local ? profile.user : $('localUser').value;
    $('phoneHelp').open = !profile.local;
    $('phoneNotice').textContent = '';
    show('phone'); return;
  }
  pending = id;
  for (const field of ['host','port','user','path']) $(field).value = profile[field] || (field === 'port' ? '22' : '');
  $('error').textContent = '';
  show('setup');
}
function fit() {
  const a = sessions[current];
  if (page !== 'console' || !a.term) return;
  a.fit.fit();
}
function launch(i,task = '') {
  const a = sessions[i];
  a.state = 'starting';
  resetAuth(a);
  a.term.reset();
  a.term.writeln('Connecting to '+a.name+'…');
  if (task) Relay.launchWithTask(i,a.term.cols,a.term.rows,task);
  else Relay.launch(i,a.term.cols,a.term.rows);
  draw();
}
function openAgent(i,task = '') {
  if (!online) { setup(i); return; }
  $('authCode').value = '';
  $('codeForm').hidden = true;
  current = i;
  show('console');
  for (const a of sessions) if (a.screen) a.screen.hidden = true;
  const a = sessions[i];
  if (!a.term) {
    a.screen = document.createElement('div');
    a.screen.className = 'screen';
    $('screens').append(a.screen);
    a.term = new Terminal({allowProposedApi:true,linkHandler:{activate:(_event,url)=>openTerminalUrl(url)},fontSize:13, scrollback:2000, cursorBlink:true,theme:{background:'#14231d',foreground:'#e8f4e3',cursor:'#d9f99d'}});
    a.fit = new FitAddon.FitAddon();
    a.term.loadAddon(a.fit);
    a.term.open(a.screen);
    installAuth(a);
    a.term.onData(data=>{ if (a.state === 'running') Relay.write(i,data); });
    a.term.onResize(({cols,rows})=>Relay.resize(i,cols,rows));
  }
  a.screen.hidden = false;
  fit();
  if (a.state === 'idle' || (task && a.state === 'ended')) launch(i,task);
  else if (task) a.draftTask = task;
  $('pasteTask').hidden = !a.draftTask;
  draw();
}
function clearSessions() {
  for (const a of sessions) {
    if (a.term) { a.term.dispose(); a.screen.remove(); a.term = a.screen = null; }
    resetAuth(a);
    a.state = 'idle';
  }
}
function busy(value) {
  connecting = value;
  $('localSubmit').disabled = $('remoteInstead').disabled = $('localInstead').disabled = value;
  $('localSubmit').textContent = value ? 'Connecting…' : 'Connect this phone';
  $('submit').disabled = value;
  $('submit').textContent = value ? 'Connecting…' : 'Connect';
}
window.receive = function(type,id,data,token) {
  if (type==='chatError' || type==='chatStarted') { chatEvent(type,id); return; }
  if (type==='openChat') { openProjectChat(); return; }
  if (type.startsWith('repo')) { projectEvent(type,id); return; }
  if (type === 'phoneNotice') { $('phoneNotice').textContent = id; return; }
  if (type === 'connected') {
    online = true; busy(false); profile = JSON.parse(Relay.settings());
    show('home');
    loadSavedProject();
    if (pending === 'projects') editProjects();
    else if (pending === 'team') show('team');
    else if (pending !== null) openAgent(pending);
    else show('team');
    pending = null;
  } else if (type === 'offline') {
    online = false; resetProjectUI(); busy(false); clearTeam(); clearSessions(); show('home');
  } else if (type === 'failure') {
    busy(false); $(page === 'phone' ? 'phoneNotice' : 'error').textContent = id;
  } else {
    const a = sessions[id];
    if (!a || !a.term) return;
    if (type === 'started') a.state = 'running';
    if (type === 'output') a.term.write(Uint8Array.from(atob(data), c=>c.charCodeAt(0)), () => queueLinkScan(a));
    if (type === 'ended') { a.state = 'ended'; a.term.writeln('\r\n'+data); }
  }
  draw();
};
$('otherWorkspace').onclick = () => setup(null,!prefersPhone());
$('remoteInstead').onclick = () => setup(pending,false);
$('localInstead').onclick = () => setup(pending,true);
$('termux').onclick = () => Relay.termux();
$('copySetup').onclick = () => Relay.copyPhoneSetup();
$('localForm').onsubmit = e => {
  e.preventDefault();
  if (connecting) return;
  busy(true); $('phoneNotice').textContent = '';
  Relay.connectPhone($('localUser').value.trim());
};
$('manage').onclick = () => {
  if (!online) setup(null);
  else if (window.confirm('Disconnect and pause any active chat run?')) Relay.stop();
};
$('auth').onchange = () => {
  const key = $('auth').value === 'key';
  $('keyLabel').hidden = !key; $('key').required = key;
  $('secretLabel').textContent = key ? 'Key passphrase (if encrypted)' : 'Password';
};
$('connection').onsubmit = e => {
  e.preventDefault();
  if (connecting) return;
  $('error').textContent = ''; busy(true);
  Relay.connect($('host').value.trim(),Number($('port').value),$('user').value.trim(),$('path').value,$('secret').value,$('auth').value === 'key' ? $('key').value : '');
  $('key').value = $('secret').value = '';
};
function back() {
  if (page === 'home') return false;
  if (page === 'setup' || page === 'phone') {
    if (connecting) Relay.stop();
    pending = null; $('key').value = $('secret').value = '';
  }
  show('home'); return true;
}
window.goBack = back;
$('phoneBack').onclick = $('cancel').onclick = $('backHome').onclick = back;
$('relaunch').onclick = () => launch(current);
for (const [label,key] of [['Esc','\x1b'],['Tab','\t'],['Ctrl-C','\x03'],['↑','\x1b[A'],['↓','\x1b[B'],['Enter','\r']]) {
  const b = button(label,()=>{ if (sessions[current].state === 'running') Relay.write(current,key); });
  b.onmousedown = e=>e.preventDefault();
  $('keys').append(b);
}
window.addEventListener('resize', fit);
if ('ResizeObserver' in window) new ResizeObserver(fit).observe($('screens'));
draw();
