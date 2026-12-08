'use strict';

let snapshot = {}, chatError = '', sending = false, renderedMessages = '';
let activityVersion = '';
function elapsed(ms) {
  const seconds=Math.max(0,Math.floor(ms/1000));
  return seconds<60 ? seconds+'s' : Math.floor(seconds/60)+'m '+seconds%60+'s';
}
function renderActivity() {
  const events=snapshot.activity || [];
  const last=events[events.length-1];
  $('activityFeed').hidden=!last;
  const running=snapshot.phase==='running' && snapshot.turnStart>0;
  $('activityClock').hidden=!running;
  if(running) {
    const now=Date.now();
    $('activityClock').textContent='Turn '+elapsed(now-snapshot.turnStart)+(last?' · Last update '+elapsed(now-last.at)+' ago':'');
  }
  const version=JSON.stringify(events);
  if(version===activityVersion) return;
  activityVersion=version;
  $('activityLatest').textContent=last ? last.agent+' · '+last.detail : '';
  const list=$('activityList');
  const atEnd=list.scrollHeight-list.scrollTop-list.clientHeight<40;
  list.replaceChildren();
  for(const entry of events) {
    const row=document.createElement('li'), when=document.createElement('time'), text=document.createElement('span');
    const date=new Date(entry.at);
    when.textContent=date.toLocaleTimeString([], {hour:'2-digit',minute:'2-digit',second:'2-digit'});
    text.textContent=entry.agent+' · '+entry.detail;
    row.append(when,text);list.append(row);
  }
  if(atEnd) list.scrollTop=list.scrollHeight;
}
$('activityFeed').ontoggle=()=>{
  if($('activityFeed').open) $('activityList').scrollTop=$('activityList').scrollHeight;
};
function chatRunning() { return sending || snapshot.phase === 'running'; }
function defaultRoster() {
  return {limit:12,members:[{name:'Codex',provider:0},{name:'Claude Code',provider:1}]};
}
function roster() {
  const saved=JSON.parse(Relay.roster() || '{}');
  const cfg=saved.members ? saved : defaultRoster();
  for (const member of cfg.members) {
    if (!member.model) member.model=Relay.standardModel(member.provider);
    if (!member.effort) member.effort=Relay.standardEffort();
  }
  return cfg;
}
function clearTeam() {
  snapshot={}; chatError=''; sending=false; renderedMessages=''; $('messages').replaceChildren(); $('topic').value='';
}
function refreshChat(force=false) {
  if (!online || page!=='team') return;
  snapshot=JSON.parse(Relay.chat() || '{}');
  renderActivity();
  const log=snapshot.messages || [];
  const signature=JSON.stringify(log);
  if (signature!==renderedMessages || force) {
    const nearEnd=$('messages').scrollHeight-$('messages').scrollTop-$('messages').clientHeight<72;
    $('messages').replaceChildren();
    for (const msg of log) {
      const row=document.createElement('article'), who=document.createElement('strong'), body=document.createElement('p');
      who.textContent=msg.from; body.textContent=msg.text; row.append(who,body); $('messages').append(row);
    }
    renderedMessages=signature;
    if (nearEnd || force) $('messages').scrollTop=$('messages').scrollHeight;
  }
  $('chatRepo').textContent=(projectConfig.repos || [profile.path]).join(' · ');
  const busy=chatRunning();
  $('teamStatus').textContent=chatError || snapshot.status || 'Ready for a project task.';
  $('haltTeam').hidden=!busy;
  $('topic').disabled=$('sendTeam').disabled=$('chatMode').disabled=$('resetTeam').disabled=busy;
  $('sendTeam').textContent=(!busy && ['input','paused'].includes(snapshot.phase) && !$('topic').value.trim())?'Resume':'Send';
  if ((force || busy) && snapshot.mode) $('chatMode').value=snapshot.mode;
  $('alerts').hidden=Relay.hasAlerts();
}
function openProjectChat() { if (online) show('team'); else setup('team'); }
$('openTeam').onclick=openProjectChat;
$('chatProjects').onclick=()=>editProjects();
$('teamBack').onclick=back;
$('topic').oninput=()=>refreshChat();
$('teamForm').onsubmit=e=>{
  e.preventDefault();
  const text=$('topic').value.trim();
  if (chatRunning() || (!text && !['input','paused'].includes(snapshot.phase))) return;
  sending=true; chatError='';
  Relay.sendChat(text,$('chatMode').value,JSON.stringify(roster()));
  refreshChat();
};
function chatEvent(type,data) {
  sending=false;
  if (type==='chatError') chatError=data;
  else { chatError=''; $('topic').value=''; }
  refreshChat();
}
$('haltTeam').onclick=()=>Relay.pauseChat();
$('resetTeam').onclick=()=>{
  if (!chatRunning() && window.confirm('Clear this project conversation?')) { Relay.clearChat(); chatError=''; setTimeout(()=>refreshChat(true),100); }
};
$('alerts').onclick=()=>Relay.chatAlerts();
setInterval(()=>refreshChat(),1200);
document.addEventListener('visibilitychange',()=>{if(!document.hidden) refreshChat(true);});

function field(parent,text,input) {
  const label=document.createElement('label');label.textContent=text;label.append(input);parent.append(label);
  return input;
}
function choices(values,current) {
  const select=document.createElement('select');
  for(const [key,text] of values) select.add(new Option(text,key));
  select.value=current;return select;
}
function profileRow(m) {
  const box=document.createElement('fieldset');
  box.dataset.specialist=String(!!m.specialist);
  const title=document.createElement('legend');title.textContent=m.specialist?'Subagent':m.name;box.append(title);
  const provider=choices([['0','Codex'],['1','Claude Code']],String(m.provider));
  provider.className='provider';provider.disabled=!m.specialist;field(box,'Provider',provider);
  const name=document.createElement('input');name.className='memberName';name.value=m.name;name.required=true;name.maxLength=48;
  if (m.specialist) field(box,'Name',name); else {name.hidden=true;box.append(name);}
  const model=document.createElement('input');model.className='model';model.value=m.model || Relay.standardModel(m.provider);model.placeholder=Relay.standardModel(m.provider);model.maxLength=128;model.pattern='[a-zA-Z0-9][a-zA-Z0-9._:/\\-]*';field(box,'Model',model);
  const effort=document.createElement('select');effort.className='effort';
  function levels(v) {
    effort.replaceChildren();
    for(const level of (provider.value==='0'?['low','medium','high','xhigh']:['low','medium','high','xhigh','max'])) effort.add(new Option(level,level));
    effort.value=v || Relay.standardEffort();
  }
  const suggest=()=>model.setAttribute('list',provider.value==='0'?'codexModels':'claudeModels');
  suggest();levels(m.effort);provider.onchange=()=>{levels('');model.value=model.placeholder=Relay.standardModel(Number(provider.value));suggest();};field(box,'Effort',effort);
  const role=document.createElement('input');role.className='role';role.value=m.role || '';role.maxLength=500;role.placeholder='e.g. Review tests and edge cases';field(box,'Role',role);
  if(m.specialist){role.required=true;const remove=button('Remove subagent',()=>box.remove());remove.type='button';box.append(remove);}
  $('profiles').append(box);
}
$('chatSettings').onclick=()=>{
  $('codexModels').replaceChildren(...(projectConfig.models || []).map(id=>new Option(id,id)));
  const cfg=roster();$('profiles').replaceChildren();cfg.members.forEach(profileRow);$('maxTurns').value=cfg.limit;
  $('rosterNotice').textContent='';show('roster');
};
$('addSpecialist').onclick=()=>{
  if($('profiles').children.length>=10){$('rosterNotice').textContent='Eight subagents are already configured.';return;}
  profileRow({name:'Specialist '+($('profiles').children.length-1),provider:0,specialist:true});
};
$('rosterBack').onclick=openProjectChat;
$('rosterForm').onsubmit=e=>{
  e.preventDefault();
  const rows=Array.from($('profiles').children);
  const people=rows.map(row=>({provider:Number(row.querySelector('.provider').value),specialist:row.dataset.specialist==='true',name:row.querySelector('.memberName').value.trim(),role:row.querySelector('.role').value.trim(),model:row.querySelector('.model').value.trim(),effort:row.querySelector('.effort').value}));
  const limit=Number($('maxTurns').value);
  if(limit<people.length || new Set(people.map(p=>p.name.toLowerCase())).size!==people.length){$('rosterNotice').textContent='Use distinct names and allow at least one turn per agent.';return;}
  const members=[people.find(p=>!p.specialist && !p.provider),...people.filter(p=>p.specialist),people.find(p=>!p.specialist && p.provider)];
  Relay.saveRoster(JSON.stringify({members,limit}));openProjectChat();
};

function viewportSize() {
  const view=window.visualViewport;
  const height=Math.min(window.innerHeight,view ? view.height : window.innerHeight);
  document.documentElement.style.setProperty('--usable-height',Math.floor(height)+'px');
  if (page==='console') requestAnimationFrame(fit);
}
window.addEventListener('resize',viewportSize);
if(window.visualViewport) window.visualViewport.addEventListener('resize',viewportSize);
viewportSize();
if (Relay.notificationLaunch()) setup('team');
