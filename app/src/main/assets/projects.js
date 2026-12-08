'use strict';

let projectConfig = {}, scanned = null, scanning = false;
function loadSavedProject() {
  projectConfig = JSON.parse(typeof Relay.projects === 'function' ? Relay.projects() : '{}');
  draw();
}
function resetProjectUI() {
  projectConfig = {}; scanned = null; scanning = false;
  $('savedSet').disabled = $('scanRepos').disabled = $('repoPaths').disabled = false;
  $('projectNote').value = '';
  for (const agent of agents) agent.draftTask = '';
}
function savedWorkspaces() {
  return typeof Relay.savedProjects === 'function' ? Object.values(JSON.parse(Relay.savedProjects())) : [];
}
$('savedSet').onchange = () => {
  if (!$('savedSet').value) return;
  $('repoPaths').value = JSON.parse($('savedSet').value).join('\n');
  $('repoPaths').oninput();
};
function editProjects() {
  if (!online) { setup('projects'); return; }
  show('projects');
  if (scanning) return;
  const saved = savedWorkspaces();
  $('savedLabel').hidden = !saved.length;
  $('savedSet').replaceChildren(new Option('Choose a saved workspace',''));
  for (const entry of saved) $('savedSet').append(new Option(entry.repos.join(' + '),JSON.stringify(entry.repos)));
  scanned = null;
  $('resourcePanel').hidden = true;
  $('repoStatus').textContent = '';
  $('repoPaths').value = (projectConfig.repos || [profile.path]).join('\n');
  $('projectNote').value = projectConfig.note || '';
}
$('openProjects').onclick = editProjects;
$('projectsBack').onclick = back;
$('repoPaths').oninput = () => { scanned = null; $('resourcePanel').hidden = true; };
$('scanRepos').onclick = () => {
  const values = $('repoPaths').value.split('\n').map(s=>s.trim()).filter(Boolean);
  if (!values.length) { $('repoStatus').textContent = 'Enter a path or Git URL.'; return; }
  scanning = true; scanned = null;
  $('resourcePanel').hidden = true;
  $('savedSet').disabled = $('scanRepos').disabled = $('repoPaths').disabled = true;
  $('repoStatus').textContent = 'Loading repositories and checking resources…';
  Relay.inspectProjects(JSON.stringify(values));
};
function projectEvent(type,data) {
  scanning = false;
  $('savedSet').disabled = $('scanRepos').disabled = $('repoPaths').disabled = $('applyRepos').disabled = false;
  if (type === 'repoError') { $('repoStatus').textContent = data; return; }
  if (type === 'repoApplied') {
    for (const a of agents) {
      if (a.term) { a.term.dispose(); a.screen.remove(); a.term = a.screen = null; }
      resetAuth(a); a.state = 'idle'; a.draftTask = '';
    }
    clearTeam(); loadSavedProject(); show('team'); return;
  }
  scanned = JSON.parse(data);
  $('repoPaths').value = scanned.repos.join('\n');
  const same = entry => JSON.stringify(entry.repos) === JSON.stringify(scanned.repos);
  const previous = savedWorkspaces().find(same) || (same(projectConfig) ? projectConfig : {});
  $('projectNote').value = previous.note || '';
  $('repoStatus').textContent = [scanned.repos.length+' repositories loaded.', ...scanned.warnings].join('\n');
  $('resourcePanel').hidden = false;
  const root = $('resourceChoices');
  root.replaceChildren();
  for (const [kind,title] of [['skill','Skills'],['memory','Memory and instructions'],['tool','Portable MCP servers']]) {
    const group = scanned.items.filter(item=>item.kind === kind);
    if (!group.length) continue;
    const heading = document.createElement('h3');
    heading.textContent = title; root.append(heading);
    for (const item of group) {
      const row = document.createElement('label');
      const check = document.createElement('input');
      check.type = 'checkbox'; check.value = item.id;
      check.checked = (previous.selected || []).includes(item.id);
      row.append(check,document.createTextNode(item.label)); root.append(row);
    }
  }
  if (!scanned.items.length) root.textContent = 'No shareable files or MCP servers found.';
}
$('applyRepos').onclick = () => {
  if (!scanned) return;
  if (chatRunning()) { $('repoStatus').textContent='Pause the active project run before switching workspaces.'; return; }
  if (agents.some(a=>a.state === 'running' || a.state === 'starting') &&
      !window.confirm('Switch workspace, close the current coding terminals?')) return;
  const selected = Array.from($('resourceChoices').querySelectorAll('input:checked'),e=>e.value);
  $('applyRepos').disabled = true;
  Relay.applyProjects(JSON.stringify({repos:scanned.repos,selected,models:scanned.models || [],note:$('projectNote').value}));
};
$('pasteTask').onclick = () => {
  const a = agents[current];
  if (!a || a.state !== 'running' || !a.draftTask) return;
  a.term.paste(a.draftTask);
  a.draftTask = ''; $('pasteTask').hidden = true; a.term.focus();
};
