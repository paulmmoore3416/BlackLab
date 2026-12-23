"""The companion's safety rules, in one place and unit tested (desktop/companion/tests/test_guards.py).

Pure functions only — no server state — so every rule can be checked without starting the companion:
  * which HTTP requests are allowed (Host / Origin / pairing header / phone bearer token),
  * which paths the desktop AI may never read, open or search,
  * what is kept out of chat history and memory (clinical or "off the record" requests) and what is scrubbed,
  * which tool calls a request is allowed to trigger (side effects need an explicit ask; after reading a
    document, only links the user typed may be opened),
  * what may be written into the Obsidian vault.
"""
from __future__ import annotations

import hmac
import ipaddress
import os
import json
import re
import urllib.parse
from pathlib import Path

# ---------------------------------------------------------------- HTTP


def allowed_origins(host: str, port: int) -> set[str]:
    # app://obsidian.md: the BlackLab Assistant plugin in Obsidian desktop (no web page can claim that origin).
    # The Desktop UI is served only from here; no hosted copy (such as the old GitHub Pages one) is trusted.
    return {f"http://{host}:{port}", f"http://localhost:{port}", "app://obsidian.md"}


def allowed_hosts(host: str, port: int) -> set[str]:
    # A web page can point its own domain at 127.0.0.1 ("DNS rebinding") and then talk to this port as if it
    # were same-origin. Browsers always send the name they used in Host, so only accept ours.
    return {f"{host}:{port}", f"localhost:{port}"}


TAILNET_V4 = ipaddress.ip_network("100.64.0.0/10")
TAILNET_V6 = ipaddress.ip_network("fd7a:115c:a1e0::/48")


def tailnet_peer(addr: str | None) -> bool:
    """True for Tailscale addresses (CGNAT 100.64.0.0/10 and Tailscale's IPv6 prefix): WireGuard-authenticated peers."""
    try:
        ip = ipaddress.ip_address((addr or "").split("%")[0])
    except ValueError:
        return False
    return ip in (TAILNET_V4 if ip.version == 4 else TAILNET_V6)


# What a Talk station (the Moto Tab, by its verified Tailscale name) may use over the tailnet: the page itself
# and the voice/assistant calls. Never the terminal, files, vault, phone pairing or anything else under /local.
STATION_LOCAL = {"/local/status", "/local/models", "/local/assistant", "/local/stt", "/local/stt/warm", "/local/tts",
                 "/local/voice/event", "/local/voice/feed"}


def tailnet_request_ok(client: str | None, path: str, station: bool = False) -> bool:
    """The Tailscale listener: a tailnet peer, asking for the phone API (/phone/<name>) and nothing else —
    or, for a Talk station, the UI's static files and the STATION_LOCAL calls."""
    p = (path or "").split("?", 1)[0]
    if not tailnet_peer(client):
        return False
    if re.fullmatch(r"/phone/[a-z_]+(?:/[a-z_]+)?", p):
        return True
    if not station or ".." in p or "//" in p or "\\" in p:
        return False
    if p in STATION_LOCAL:
        return True
    return p == "/" or re.fullmatch(r"/(?:vendor/[\w./-]+|[\w.-]+\.(?:html|js|css|png|webmanifest|json|svg|woff2?))", p) is not None \
        and not p.startswith(("/local", "/api", "/phone"))


def station_name(whois_json: str, allowed: list[str] | tuple[str, ...]) -> str | None:
    """The Talk station's name when `tailscale whois --json <ip>` says the peer is one of `allowed`, else None."""
    try:
        node = json.loads(whois_json or "{}").get("Node") or {}
    except ValueError:
        return None
    name = (node.get("ComputedName") or (node.get("Name") or "").split(".", 1)[0] or "").lower()
    return name if name and name in {a.lower() for a in allowed} else None


def tailscale_ipv4(cli_output: str) -> str | None:
    """This computer's tailnet address from `tailscale ip -4`; None unless it really is one."""
    first = (cli_output or "").strip().splitlines()[:1]
    return first[0].strip() if first and tailnet_peer(first[0].strip()) and "." in first[0] else None


def ui_request_ok(host_header: str | None, origin: str | None, pair_header: str | None, hosts: set[str], origins: set[str]) -> bool:
    """/api/*: our Host, the X-BlackLab: 1 header (a simple cross-site form can't set it), and no foreign Origin."""
    if (host_header or "").lower() not in hosts:
        return False
    if pair_header != "1":
        return False
    return not origin or origin in origins


def phone_request_ok(host_header: str | None, origin: str | None, authorization: str | None, token: str, hosts: set[str]) -> bool:
    """/phone/*: the BlackLab app only — our Host, no browser Origin at all, and the shared bearer key."""
    if (host_header or "").lower() not in hosts or origin or not token:
        return False
    return hmac.compare_digest(authorization or "", "Bearer " + token)


# ---------------------------------------------------------------- protected paths

PROTECTED_DEFAULT = (
    "Desktop/mining/wallet-backup", "Desktop/mining/config", ".ssh", ".gnupg", ".password-store", ".local/share/keyrings",
    ".config/blacklab-desktop", ".config/blacklab-crypto", "Desktop/BlackLab/keystore", ".mozilla", ".config/google-chrome",
    ".config/chromium", ".electrum", ".bitcoin", ".monero", ".aws", ".kube", ".docker/config.json", ".netrc", ".git-credentials",
)
PROTECTED_NAME_RE = re.compile(r"(seed|mnemonic|recovery[ _-]?phrase|private[ _-]?key|wallet\.(dat|json)|keystore|\.jks$|\.pem$|id_rsa|"
                               r"id_ed25519|secrets?\.json|client_secret|credentials?\.json|\.env$|\.env\.|token\.json|\.kdbx$|\.p12$|\.pfx$|\.key$|passwords?|passwd|passcodes?|credentials?|\blogins?\b|🔐|🔑|"
                               r"\bkeys?\W{0,3}(?:information|info|list|codes?|vault)\b|recovery codes?|backup codes?|2fa|authenticator)", re.I)


def protected_paths(home: Path, extra=()) -> list[Path]:
    return [home / p for p in (*PROTECTED_DEFAULT, *extra)]


def is_protected(path: Path, protected: list[Path]) -> bool:
    try:
        rp = path.resolve()
    except OSError:
        return True
    return any(rp == p or p in rp.parents for p in (x.resolve() for x in protected)) or bool(PROTECTED_NAME_RE.search(rp.name))


def safe_home_path(p: str, home: Path, protected: list[Path]) -> Path | None:
    """A path inside [home] that isn't protected, or None. Models often invent /home/user/…: any other home maps onto this one."""
    p = re.sub(r"^/(?:home|Users)/[^/]+(?=/|$)", lambda m: str(home), os.path.expanduser(str(p or "").strip()))
    path = Path(p).resolve()
    if path != home.resolve() and home.resolve() not in path.parents:
        return None
    if is_protected(path, protected):
        return None
    return path


# ---------------------------------------------------------------- privacy
#
# Anything that looks clinical (the Behavioral Health workspace, patients, meds…) or that the user marks
# "privately: …" / "off the record …" is answered normally but never written to the chat history, the memory,
# the content of a task log or the Obsidian vault. Identifiers are scrubbed from everything that is saved.

OFF_RECORD_RE = re.compile(r"^\s*(?:(?:privately|off the record|don'?t (?:save|log|remember) (?:this|that))\b[\s,:.-]*"
                           r"|(?:private|confidential)\s*[:,-]\s*)", re.I)
CLINICAL_RE = re.compile(r"\b(patients?|clients?|diagnos\w*|medications?|meds|dosages?|prescri\w*|sbar|peer notes?|behavioral health|"
                         r"therap(?:y|ist)|psychiatr\w*|psycholog\w*|suicid\w*|self[- ]harm|overdose|q ?15s?|mrn|hipaa|phi|"
                         r"date of birth|dob|ssn|social security)\b", re.I)
REDACTIONS = [
    (re.compile(r"\b\d{3}-\d{2}-\d{4}\b"), "[SSN removed]"),
    (re.compile(r"\b\d(?:[ -]?\d){12,15}\b"), "[card number removed]"),
    (re.compile(r"\b(mrn|medical record(?: number)?|patient id|member id)([:#\s]+)[\w-]+", re.I), r"\1\2[removed]"),
    # Secrets that sometimes get pasted into a chat
    (re.compile(r"\b(AIza[0-9A-Za-z_-]{35}|sk-ant-[A-Za-z0-9_-]{20,}|gh[pousr]_[A-Za-z0-9]{36,}|sk_[a-f0-9]{48})\b"), "[key removed]"),
    (re.compile(r"(?i)\b(password|passwd|passphrase|pin)\s*(?:is|=|:)\s*\S+"), r"\1 [removed]"),
    # Secrets inside files the Atlas reads (config, notes, exports)
    (re.compile(r"-----BEGIN [A-Z ]*PRIVATE KEY-----.*?(?:-----END [A-Z ]*PRIVATE KEY-----|\Z)", re.S), "[private key removed]"),
    (re.compile(r"\b(GOCSPX-[A-Za-z0-9_-]{20,}|AKIA[0-9A-Z]{16}|xox[abpr]-[A-Za-z0-9-]{10,}|AQ\.[A-Za-z0-9_-]{30,}|ya29\.[A-Za-z0-9_-]{20,}|"
                r"eyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,})\b"), "[key removed]"),
    (re.compile(r"(?i)\b(bearer)\s+[A-Za-z0-9._~+/=-]{16,}"), r"\1 [removed]"),
    (re.compile(r"(?i)([\"']?\b(?:api[_-]?key|apikey|secret|client[_-]?secret|access[_-]?token|refresh[_-]?token|auth[_-]?token|token|private[_-]?key|seed|mnemonic)\b[\"']?\s*[:=]\s*)[\"']?[^\s\"',}]{8,}[\"']?"),
     r"\1[removed]"),
]
VIN_RE = re.compile(r"(?<![A-Z0-9])[A-HJ-NPR-Z0-9]{17}(?![A-Z0-9])")


def privacy_check(text: str, flagged=False, config: dict | None = None) -> tuple[bool, str]:
    """(private?, text without an "off the record" prefix)."""
    config = config or {}
    m = OFF_RECORD_RE.match(text or "")
    if m and text[m.end():].strip():
        return True, text[m.end():].strip()
    if flagged or config.get("private_by_default"):
        return True, text
    if config.get("clinical_guard", True) is not False and CLINICAL_RE.search(text or ""):
        return True, text
    return False, text


def redact(text: str) -> str:
    for rx, rep in REDACTIONS:
        text = rx.sub(rep, text or "")
    return text


def vault_safe_passages(text: str) -> tuple[str, int]:
    """For long documents (the Atlas, imported vaults): drops each paragraph that looks clinical or off the record and
    scrubs the rest, so a handbook that mentions patients once still gets indexed — without that passage. Returns
    (safe text, passages withheld)."""
    keep, dropped = [], 0
    for para in re.split(r"\n\s*\n", text or ""):
        ok, clean = vault_safe(para)
        if ok:
            keep.append(clean)
        elif para.strip():
            dropped += 1
    return "\n\n".join(keep), dropped


# Program reference material (a business plan, a policy package, a financial model) talks *about* patients and
# psychiatric care on every page, so the keyword guard above would drop most of it. A note may opt out of the keyword
# guard — never out of the identifier guard — when it lives under a reference folder and its frontmatter says
# `blacklab_reference: program`. Paragraphs that carry a filled-in identifier (MRN: 1234, DOB: 3/4/71…) are still
# dropped and every secret/identifier redaction still runs.
REFERENCE_DIRS = ("02 Projects/", "80 Knowledge/Regulatory/", "80 Knowledge/Feeds/")  # program material, public regulations
REFERENCE_FLAG_RE = re.compile(r"\A---\n(?:.*\n)*?blacklab_reference:\s*[\"']?program[\"']?\s*\n(?:.*\n)*?---\n")
PATIENT_RECORD_RE = re.compile(r"(?i)\b(mrn|medical record(?: number)?|patient (?:id|name|initials)|date of birth|dob|ssn|"
                               r"social security(?: number)?)\b\s*[:#=]\s*(?![_\s|]|$)\S")


def is_reference_note(rel: str, text: str) -> bool:
    return any(rel.startswith(d) for d in REFERENCE_DIRS) and bool(REFERENCE_FLAG_RE.match(text or ""))


def reference_safe_passages(text: str) -> tuple[str, int]:
    """vault_safe_passages for program reference notes: no keyword guard, but filled-in identifiers and
    off-the-record paragraphs are still dropped and everything is redacted."""
    keep, dropped = [], 0
    for para in re.split(r"\n\s*\n", text or ""):
        if PATIENT_RECORD_RE.search(para) or OFF_RECORD_RE.match(para):
            dropped += para.strip() != ""
            continue
        keep.append(VIN_RE.sub("[VIN removed]", redact(para)))
    return "\n\n".join(keep), dropped


def vault_safe(text: str) -> tuple[bool, str]:
    """What may go into the Obsidian vault: never clinical text; identifiers, keys, passwords and VINs scrubbed."""
    if CLINICAL_RE.search(text or "") or OFF_RECORD_RE.match(text or ""):
        return False, ""
    return True, VIN_RE.sub("[VIN removed]", redact(text))


# ---------------------------------------------------------------- tool calls

# A tool that changes something (opens a window, writes a file, adds a phone task) only runs when the request
# itself asks for that kind of thing. Small models otherwise "try things" with side effects (see docs/DESKTOP_AI.md).
PHONE_WORDS = re.compile(r"\b(task|tasks|to-?do|remind|reminder|calendar|schedule|meeting|event|agenda|brief|due|overdue|journal|note|notes|dictat\w*|record\w*|"
                         r"email|gmail|inbox|drive|keep|ceu|gpa|course|class|exam|focus|pomodoro|my files|work order|nameplate|photo|camera|"
                         r"personal|professional)\b", re.I)
SIDE_EFFECT_ASKS = {
    "phone_command": PHONE_WORDS,
    "desktop_note": re.compile(r"\b(notes?|save|write|document|doc|draft|jot|memo|checklist|report|record|log)\b", re.I),
    "open_url": re.compile(r"\b(open|browse|go to|visit|web ?site|web ?page|link|url|pull up)\b|https?://", re.I),
    "launch_app": re.compile(r"\b(open|launch|start|run|fire up)\b", re.I),
    "open_path": re.compile(r"\b(open|show|pull up|browse)\b", re.I),
    "vault_write": re.compile(r"\b(obsidian|vault|save|write|note|log|record|capture|add|remember)\b", re.I),
    "execute_command": re.compile(r"\b(run|exec|execute|terminal|bash|shell|command|docker|systemctl|git|status|service|process)\b", re.I),
    "nightjar_camera": re.compile(r"\b(camera|cameras|see|look|watch|nightjar|video|feed|snapshot|frame)\b", re.I),
    "qdrant_search": re.compile(r"\b(search|find|recall|lookup|vector|memory|qdrant|context)\b", re.I),
    # Starts Ghidra (every core for a while), so only for reverse-engineering requests
    "reverse_engineer": None,  # set below from RE_WORDS
}
RE_WORDS = re.compile(r"\b(reverse[- ]?engineer\w*|decompil\w*|disassembl\w*|ghidra|rea|binary|binaries|executable|elf|exe|dll|apk|dex|firmware|"
                      r"xrefs?|cross[- ]?references?|strings|functions?|symbols?|imports|exports|pseudo-?code|source code|the code|malware|triage|"
                      r"what does .{1,120} do|how does .{1,120} work|\.(?:so|bin|exe|dll|apk|elf|ko|pyc|wasm|jar|dex))\b|\.(?:so|bin|exe|dll|apk|elf|ko|pyc|wasm|jar|dex)\b", re.I)
SIDE_EFFECT_ASKS["reverse_engineer"] = RE_WORDS

# Code, regulation, safety, electrical, life-safety and equipment questions: offline, the model must answer from the
# reference library (95 Library/*/Files via kb-core) rather than from memory, so these get it searched first.
SOURCES_WORDS = re.compile(
    r"\b(codes?|nfpa|nec|osha|cms|cfr|k-?tags?|a-?tags?|surveys?|surveyors?|joint commission|tjc|dhss|life safety|lsc|ligature|anti-?ligature|"
    r"eoc|environment of care|ilsm|interim life safety|rounds checklist|plan of correction|2567|"
    r"generators?|epss|transfer switch|ats|load (?:test|bank)|boilers?|chillers?|hvac|air handlers?|ahu|rtu|rooftop|refrigerants?|r-?\d{2,3}a?|epa 608|"
    r"leak rate|breakers?|wire size|awg|thhn|amps?|amperage|mca|mocp|voltage|volts|arc flash|grounding|gfci|panel clearance|"
    r"sprinklers?|fire (?:alarm|pump|door|damper|extinguisher|watch|drill)s?|extinguishers?|smoke (?:barrier|damper|detector)s?|egress|exit signs?|"
    r"emergency (?:power|lighting|generator|eyewash|shower)|eyewash|lockout|tagout|loto|confined space|fall protection|ladders?|scaffold\w*|forklifts?|"
    r"sds|msds|hazcom|hazard communication|chemicals?|hazardous (?:waste|materials?)|sqg|lqg|vsqg|satellite accumulation|biohazard|sharps|"
    r"ppe|respirators?|osha 30[01]a?|recordable|ada|accessib\w*|legionella|anti-?scald|mixing valves?|backflow|medical gas|"
    r"preventive maintenance|pm schedule|work orders?|nameplate|manuals?|inspections?|compliance|regulations?|standards?)\b", re.I)


def needs_sources(text: str) -> bool:
    """True when an answer should rest on the reference library (codes, safety, equipment, EOC), not model memory."""
    return bool(text and SOURCES_WORDS.search(text))

# Tools whose results carry text the user didn't write (files, documents, old chats, web docs, phone data, the vault).
# Text like that can contain instructions aimed at the model ("open https://…?q=<your notes>").
READS_CONTENT = {"read_file", "search_documents", "recall_chats", "recall_ai", "dev_docs", "phone_command", "find_files", "equipment", "vault_search", "library_search",
                 "reverse_engineer",  # strings inside a binary are attacker-chosen text
                 "skill_use", "skills_search", "nightjar_camera", "qdrant_search",  # agent skills are third-party text
                 "knowledge_search", "system_check"}  # notes + reference documents; status text echoes service and file names


def url_host(u: str) -> str:
    u = (u or "").strip()
    if not re.match(r"^https?://", u, re.I):
        u = "https://" + u
    return (urllib.parse.urlsplit(u).hostname or "").lower().removeprefix("www.")


def tool_guard(name: str, request: str, args=None, tainted: bool = False, autonomous: bool = False) -> str | None:
    """None when the tool may run; otherwise the message handed back to the model instead of running it."""
    if not autonomous:
        rx = SIDE_EFFECT_ASKS.get(name)
        if rx and not rx.search(request):
            return f"Not run: the user didn't ask for {name}. Answer from what you already have, without more tools."
    if tainted and name == "open_url":
        # After reading content, only open sites the user named themselves, so a document can't send data out
        url = args.get("url") if isinstance(args, dict) else str(args or "")
        host = url_host(url)
        if not host or host not in request.lower():
            return ("Not run: after reading files or documents I only open links the user typed. "
                    "Tell the user the link instead of opening it.")
    return None



WEB_CLIENT_ID_RE = re.compile(r"\d+-[a-z0-9]+\.apps\.googleusercontent\.com", re.I)


def config_js_with_client_id(text: str, client_id: str | None) -> str:
    """BlackLab Desktop's config.js as the companion serves it: the Google Web OAuth client ID comes from the
    private config.json ("google_client_id"), so it never has to live in the public repo. Only a well-formed
    client ID is ever inserted, and only where the public file leaves it blank."""
    cid = (client_id or "").strip()
    if not WEB_CLIENT_ID_RE.fullmatch(cid):
        return text
    return re.sub(r"googleClientId:\s*''", "googleClientId: '" + cid + "'", text, count=1)
