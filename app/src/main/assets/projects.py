"""Relay project launcher. Runs on the connected host, including Termux."""
import base64
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
from urllib.parse import urlsplit
try:
    import tomllib
except ImportError:
    tomllib = None

HOME = Path.home()
STORE = HOME / ".local/share/relay-android"

def digest(data):
    return hashlib.sha256(data.encode()).hexdigest()[:20]

def checkout(value):
    scp = re.fullmatch(r"([a-zA-Z0-9._-]+@[a-zA-Z0-9.-]+):([^\s]+)",value)
    if scp:
        value = "ssh://"+scp[1]+"/"+scp[2].lstrip("/")
    if not value.startswith(("https://", "ssh://")):
        path = Path(value).expanduser()
        if not path.is_absolute():
            raise ValueError("Use an absolute checkout path, ~/path, or a Git URL.")
        return path.resolve()
    url = urlsplit(value)
    if not url.hostname or url.password or (url.scheme == "https" and url.username) or url.query or url.fragment:
        raise ValueError("Use a Git URL without embedded credentials or query parameters.")
    name = re.sub(r"[^\w.-]", "-", Path(url.path).stem) or "repo"
    parent = STORE / "checkouts" / digest(value)
    parent.mkdir(parents=True, exist_ok=True)
    target = parent / ("repo-" + name)
    if not target.exists():
        temp = Path(tempfile.mkdtemp(dir=parent))
        try:
            subprocess.run(["git", "clone", "--", value, str(temp)], check=True,
                           env=dict(os.environ, GIT_TERMINAL_PROMPT="0"), stdout=sys.stderr)
            try:
                temp.rename(target)
            except OSError:
                if not target.is_dir():
                    raise
        finally:
            if temp.exists():
                shutil.rmtree(temp)
    return target

def roots(values):
    result = []
    for value in values:
        path = checkout(value)
        output = subprocess.check_output(["git", "-C", str(path), "rev-parse", "--show-toplevel"], text=True)
        root = Path(output.rstrip("\n")).resolve()
        if root not in result:
            result.append(root)
    if not result:
        raise ValueError("Choose at least one Git repository.")
    return result

def portable(server):
    if not isinstance(server, dict):
        return False
    if set(server) <= {"type","command","args"} and server.get("type","stdio") == "stdio":
        return isinstance(server.get("command"), str) and isinstance(server.get("args",[]),list) and all(isinstance(a,str) for a in server.get("args",[]))
    if set(server) <= {"type","url"} and server.get("type","http") == "http":
        url = urlsplit(server.get("url",""))
        return url.scheme == "https" and bool(url.hostname) and not (url.username or url.password or url.query or url.fragment)
    return False

def guest_root():
    return Path(os.environ.get("PREFIX","/data/data/com.termux/files/usr"))/"var/lib/proot-distro/containers/relay-node/rootfs"

def catalog(repos, phone):
    found = {}
    warnings = []
    def add(kind, label, file, origin="", name="", server=None):
        fingerprint = json.dumps(server,sort_keys=True) if server is not None else ""
        key = digest(str(file)+"\n"+kind+"\n"+name+"\n"+fingerprint)
        found[key] = dict(id=key,kind=kind,label=label,file=file,origin=origin,name=name,server=server)
    def notes(paths, title):
        for path in sorted(set(paths)):
            if path.is_file():
                add("memory",title+" · "+path.name,path)
    def skills(path, title):
        for skill in sorted(path.glob("*/SKILL.md")):
            if skill.is_file():
                add("skill",title+" · "+skill.parent.name,skill)
    def tools(path, origin, title, section=None):
        if not path.is_file():
            return
        try:
            if origin == "Codex":
                if tomllib is None:
                    warnings.append("Python 3.11+ is needed to import Codex MCP definitions.")
                    return
                servers = tomllib.loads(path.read_text()).get("mcp_servers",{})
            else:
                data = json.loads(path.read_text())
                if section is not None:
                    data = data.get("projects",{}).get(section,{})
                servers = data.get("mcpServers",{})
            for name,server in servers.items():
                if portable(server):
                    destination = server.get("command") or urlsplit(server["url"]).hostname
                    add("tool",title+" · "+name+" ("+destination+")",path,origin,(section or "")+"\n"+name,server)
                else:
                    warnings.append(title+" · "+name+" uses provider-specific settings and stays native.")
        except (ValueError,OSError,AttributeError) as err:
            warnings.append("Could not read "+str(path)+": "+str(err))
    cc = Path(os.environ.get("CODEX_HOME", HOME/".codex"))
    guest = guest_root()/"root"
    ch = guest if phone else HOME
    claude = ch/".claude" if phone else Path(os.environ.get("CLAUDE_CONFIG_DIR",ch/".claude"))
    skills(HOME/".agents/skills","User · Codex")
    skills(cc/"skills","User · Codex")
    skills(claude/"skills","User · Claude")
    notes([cc/"AGENTS.md",cc/"memories/MEMORY.md",cc/"memories/memory_summary.md",claude/"CLAUDE.md"],"User")
    tools(cc/"config.toml","Codex","User · Codex")
    tools(ch/".claude.json","Claude","User · Claude")
    for repo in repos:
        title = repo.name
        skills(repo/".agents/skills",title+" · Codex")
        skills(repo/".claude/skills",title+" · Claude")
        notes([repo/name for name in ["AGENTS.md","CLAUDE.md","CLAUDE.local.md",".claude/CLAUDE.md"]],title)
        project_key = re.sub(r"[^a-zA-Z0-9]", "-", str(repo))
        notes((claude/"projects"/project_key/"memory").glob("*.md"),title+" · Claude memory")
        tools(repo/".codex/config.toml","Codex",title+" · Codex")
        tools(repo/".mcp.json","Claude",title+" · Claude")
        tools(ch/".claude.json","Claude",title+" · Claude",str(repo))
    return found, list(dict.fromkeys(warnings))

def toml_value(value):
    if isinstance(value,dict):
        return "{"+", ".join(json.dumps(k)+" = "+toml_value(v) for k,v in value.items())+"}"
    return json.dumps(value,ensure_ascii=False)

def launch(repos, items, config, phone, agent, mode, task):
    # All paths stay stable between launches so native per-project memory has a stable key.
    os.chdir(repos[0])
    names = ["codex","claude"]
    args = [names[agent]]
    if agent == 0 and mode in ("team","implement"):
        args += ["exec","--json"]
    profile = config.get("_agent",{})
    model = profile.get("model","").strip()
    effort = profile.get("effort","")
    if model:
        if not re.fullmatch(r"[a-zA-Z0-9][a-zA-Z0-9._:/-]{0,127}",model):
            raise ValueError("Invalid model ID")
        args += ["--model",model]
    if effort:
        if effort not in (["low","medium","high","xhigh"] if agent == 0 else ["low","medium","high","xhigh","max"]):
            raise ValueError("Invalid effort for this agent")
        args += ["-c",'model_reasoning_effort='+json.dumps(effort)] if agent == 0 else ["--effort",effort]
    context = []
    if config.get("note","").strip():
        context.append("Shared project memory:\n"+config["note"])
    for item in items:
        if item["kind"] in ("skill","memory"):
            path = item["file"]
            if path.stat().st_size > 96*1024:
                raise ValueError("Selected context is too large: "+str(path))
            context.append(item["kind"].title()+" · "+str(path)+"\n"+path.read_text())
    text = "\n\n".join(context)
    if len(text.encode()) > 100000:
        raise ValueError("Choose fewer memories or skills. Combined context exceeds 100 KB.")
    imports = {}
    for item in items:
        secondary = any(p in item["file"].parents or item["name"].startswith(str(p)+"\n") for p in repos[1:])
        if item["kind"] != "tool" or (not secondary and item["origin"] == ["Codex","Claude"][agent]):
            continue
        name = "relay_"+re.sub(r"[^a-zA-Z0-9_-]","_",item["name"].split("\n")[-1])[:40]+"_"+item["id"][:6]
        spec = dict(item["server"])
        if agent == 0:
            spec.pop("type",None)
            args += ["-c","mcp_servers."+name+"="+toml_value(spec)]
        elif agent == 1:
            if "url" in spec:
                spec["type"] = "http"
            imports[name] = spec
    if imports and agent == 1:
        args += ["--mcp-config",json.dumps({"mcpServers":imports})]
    for repo in repos[1:]:
        args += ["--add-dir",str(repo)]
    if mode in ("team","implement"):
        if agent == 0:
            args += ["--sandbox","workspace-write" if mode == "implement" else "read-only","-"]
        else:
            args += ["-p","--verbose","--output-format","stream-json"]
            args += ["--permission-mode","acceptEdits"] if mode == "implement" else ["--tools","Read,Grep,Glob"]
        if text:
            # Combine the shared context with the original thread on stdin.
            with tempfile.TemporaryFile() as stream:
                stream.write(text.encode()+b"\n\n"+sys.stdin.buffer.read())
                stream.seek(0)
                os.dup2(stream.fileno(),0)
    else:
        if agent == 1 and text:
            args += ["--append-system-prompt",text]
            text = ""
        prompt = "\n\n".join(x for x in [text,task] if x)
        if prompt:
            args += ["--",prompt]
    if phone and agent != 0:
        mounts = list(repos)
        for item in items:
            if item["kind"] == "skill" and not any(p in item["file"].parents for p in mounts):
                mounts.append(item["file"].parent)
        cmd = ["proot-distro","login","relay-node"]
        for path in mounts:
            if ":" in str(path):
                raise ValueError("Termux Linux mounts require paths without a colon.")
            cmd += ["--bind",str(path)+":"+str(path)]
        cmd += ["--work-dir",str(repos[0]),"--","/usr/local/bin/"+args[0]]+args[1:]
        args = cmd
    os.execvp(args[0],args)

def codex_models():
    cache = Path(os.environ.get("CODEX_HOME", HOME/".codex"))/"models_cache.json"
    try:
        models = json.loads(cache.read_text())["models"]
        return sorted({m["slug"] for m in models if isinstance(m.get("slug"), str)
                       and m.get("visibility", "list") == "list"})
    except (OSError,ValueError,TypeError,KeyError,AttributeError):
        return []

def main():
    action, encoded, local, *params = sys.argv[1:]
    config = json.loads(base64.b64decode(encoded))
    phone = local == "1"
    repos = [Path(config["base"])] if action == "run" and "base" in config else roots(config["repos"])
    resources, warnings = catalog(repos,phone)
    if action == "inspect":
        print(json.dumps({"repos":list(map(str,repos)),"items":[{k:v[k] for k in ("id","kind","label")} for v in resources.values()],"warnings":warnings,"models":codex_models()}))
        return
    selected = []
    for key in config.get("selected",[]):
        if key not in resources:
            raise ValueError("A selected resource moved. Rescan the project in Projects.")
        selected.append(resources[key])
    launch(repos,selected,config,phone,int(params[0]),params[1],params[2] if len(params)>2 else "")

if __name__ == "__main__":
    try:
        main()
    except (ValueError,KeyError,OSError,subprocess.CalledProcessError) as error:
        sys.exit("Relay: "+str(error))
