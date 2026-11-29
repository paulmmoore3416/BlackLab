"""Two speaking voices for BlackLab Desktop, chosen per reply.

  narrator — deep, warm, unhurried: briefings, schedules, explanations, anything serious or long.
  buddy    — gravelly, laid-back, easy chuckle: small talk, jokes, quick casual answers.

config.json:
  "voice": {"personas": {"narrator": {"voice_id": "...", "name": "The Narrator"},
                         "buddy":    {"voice_id": "...", "name": "The Buddy"}}}

The browser sends the question it asked (prompt), the reply, and the device's choice (auto / narrator / buddy);
"switch to the narrator" / "switch to the buddy" / "switch voices automatically" set that choice (app.js, VOICE_SWITCH).
Pure functions, unit tested.
"""
from __future__ import annotations

import re

PERSONAS = ("narrator", "buddy")

# Per-voice delivery (ElevenLabs voice_settings): the narrator steadier and a touch slower, the buddy looser.
SETTINGS = {
    "narrator": {"stability": 0.55, "similarity_boost": 0.8, "style": 0.25, "use_speaker_boost": True, "speed": 0.92},
    "buddy": {"stability": 0.35, "similarity_boost": 0.75, "style": 0.45, "use_speaker_boost": True, "speed": 1.0},
}

_SERIOUS = re.compile(
    r"\b(brief|briefing|schedule|calendar|agenda|due|deadline|work ?orders?|tasks?|to-?do|status|report|summar|explain|how (do|does|can|should|to)|"
    r"why|what is|what are|define|steps?|procedure|policy|budget|compliance|inspection|safety|emergency|alarm|outage|leak|fire|"
    r"email|meeting|appointment|reminder|weather|news|study|exam|homework|assignment|course|grade|health|medical|doctor)\b", re.I)
_CASUAL = re.compile(
    r"\b(joke|funny|lol|lmao|haha|heh|dude|bro|man|what'?s up|sup|how are you|how'?s it going|hey|hi|hello|yo|thanks|thank you|"
    r"cool|awesome|nice|bored|chill|relax|weekend|game|movie|music|pizza|beer|snack|fun|vibe|roast|hang)\b", re.I)


def choose(prompt: str, reply: str, pinned: str = "auto") -> str:
    """Which persona speaks this reply."""
    if pinned in PERSONAS:
        return pinned
    prompt, reply = prompt or "", reply or ""
    serious = len(_SERIOUS.findall(prompt)) * 2 + len(_SERIOUS.findall(reply[:600]))
    casual = len(_CASUAL.findall(prompt)) * 2 + len(_CASUAL.findall(reply[:600]))
    if len(reply) > 320 or re.search(r"(^|\n)\s*([-•*]|\d+[.)])\s", reply):  # long answers and lists read best slow and steady
        serious += 2
    if len(reply) < 90:
        casual += 1
    return "buddy" if casual > serious else "narrator"


def resolve(config: dict, prompt: str, reply: str, pinned: str = "auto") -> tuple[str, str | None, dict | None]:
    """(persona, voice_id, voice_settings) from config.json; voice_id None when that persona isn't set up."""
    who = choose(prompt, reply, pinned)
    p = ((config.get("voice") or {}).get("personas") or {}).get(who) or {}
    return who, (p.get("voice_id") or None), dict(SETTINGS[who], **(p.get("settings") or {}))
