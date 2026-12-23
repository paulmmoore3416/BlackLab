"""Run:  python3 -m unittest discover -s desktop/companion/tests   (standard library only)."""
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import guards  # noqa: E402

HOSTS = guards.allowed_hosts("127.0.0.1", 8770)
ORIGINS = guards.allowed_origins("127.0.0.1", 8770)


class HttpGuards(unittest.TestCase):
    def test_ui_requests(self):
        ok = guards.ui_request_ok
        self.assertTrue(ok("127.0.0.1:8770", None, "1", HOSTS, ORIGINS))
        self.assertTrue(ok("localhost:8770", "http://localhost:8770", "1", HOSTS, ORIGINS))
        self.assertFalse(ok("127.0.0.1:8770", "https://paulmmoore3416.github.io", "1", HOSTS, ORIGINS), "no hosted copy")
        self.assertFalse(ok("evil.example:8770", None, "1", HOSTS, ORIGINS), "DNS rebinding")
        self.assertFalse(ok("127.0.0.1:8770", "https://evil.example", "1", HOSTS, ORIGINS), "foreign origin")
        self.assertFalse(ok("127.0.0.1:8770", None, None, HOSTS, ORIGINS), "no pairing header")

    def test_phone_requests(self):
        ok = guards.phone_request_ok
        self.assertTrue(ok("127.0.0.1:8770", None, "Bearer abc", "abc", HOSTS))
        self.assertFalse(ok("127.0.0.1:8770", None, "Bearer abd", "abc", HOSTS))
        self.assertFalse(ok("127.0.0.1:8770", "http://127.0.0.1:8770", "Bearer abc", "abc", HOSTS), "browsers never get /phone")
        self.assertFalse(ok("127.0.0.1:8770", None, "Bearer ", "", HOSTS), "no token configured")


class Tailnet(unittest.TestCase):
    """The optional Tailscale listener serves the phone API only, and only to tailnet peers."""

    def test_only_tailnet_peers(self):
        self.assertTrue(guards.tailnet_peer("100.90.1.2"))
        self.assertTrue(guards.tailnet_peer("fd7a:115c:a1e0::1"))
        self.assertFalse(guards.tailnet_peer("192.168.1.20"))
        self.assertFalse(guards.tailnet_peer("100.128.0.1"))  # just outside 100.64.0.0/10
        self.assertFalse(guards.tailnet_peer("127.0.0.1"))
        self.assertFalse(guards.tailnet_peer("not an ip"))

    def test_only_the_phone_api(self):
        ok = lambda path: guards.tailnet_request_ok("100.90.1.2", path)  # noqa: E731
        self.assertTrue(ok("/phone/status"))
        self.assertTrue(ok("/phone/generate"))
        self.assertTrue(ok("/phone/jobs/ack"))
        self.assertTrue(ok("/phone/upload?name=a.pdf"))
        for p in ("/", "/local/status", "/api/notes", "/phone", "/phonex/status", "/phone/../local/status", "/index.html"):
            self.assertFalse(ok(p), p)
        self.assertFalse(guards.tailnet_request_ok("192.168.1.20", "/phone/status"))

    def test_talk_station_gets_the_page_and_voice_only(self):
        ok = lambda path: guards.tailnet_request_ok("100.90.1.9", path, station=True)  # noqa: E731
        for p in ("/", "/index.html", "/app.js", "/app.css", "/icon-192.png", "/manifest.webmanifest", "/vendor/xterm/xterm.css",
                  "/local/status", "/local/assistant", "/local/stt", "/local/tts", "/local/voice/feed?since=3", "/phone/status"):
            self.assertTrue(ok(p), p)
        for p in ("/local/term/open", "/local/vault/write", "/local/pull", "/local/open", "/local/jobs", "/api/notes",
                  "/local/../local/term/open", "/../etc/passwd", "/vendor/../app.js", "//etc/passwd", "/local/statusx"):
            self.assertFalse(ok(p), p)
        self.assertFalse(guards.tailnet_request_ok("192.168.1.20", "/", station=True))
        self.assertFalse(guards.tailnet_request_ok("100.90.1.9", "/"))  # not a station: phone API only

    def test_station_name_from_whois(self):
        j = '{"Node": {"Name": "moto-tab.example-tailnet.ts.net.", "ComputedName": "moto-tab"}}'
        self.assertEqual(guards.station_name(j, ["moto-tab"]), "moto-tab")
        self.assertIsNone(guards.station_name(j, ["other"]))
        self.assertIsNone(guards.station_name('{"Node": {"Name": "moto-tab-evil.x.ts.net."}}', ["moto-tab"]))
        self.assertIsNone(guards.station_name("not json", ["moto-tab"]))
        self.assertIsNone(guards.station_name("", ["moto-tab"]))

    def test_tailscale_ipv4_from_cli_output(self):
        self.assertEqual(guards.tailscale_ipv4("100.101.102.103\n"), "100.101.102.103")
        self.assertIsNone(guards.tailscale_ipv4(""))
        self.assertIsNone(guards.tailscale_ipv4("192.168.1.4\n"))  # never bind anything that isn't the tailnet


class Paths(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.home = Path(self.tmp.name) / "paul"
        (self.home / ".ssh").mkdir(parents=True)
        (self.home / "Documents").mkdir()
        self.protected = guards.protected_paths(self.home)

    def tearDown(self):
        self.tmp.cleanup()

    def test_protected(self):
        self.assertTrue(guards.is_protected(self.home / ".ssh" / "id_ed25519", self.protected))
        self.assertTrue(guards.is_protected(self.home / "Documents" / "wallet.dat", self.protected))
        self.assertTrue(guards.is_protected(self.home / "Documents" / "seed words.txt", self.protected))
        self.assertFalse(guards.is_protected(self.home / "Documents" / "budget.xlsx", self.protected))

    def test_safe_home_path(self):
        safe = lambda p: guards.safe_home_path(p, self.home, self.protected)  # noqa: E731
        self.assertEqual(self.home / "Documents" / "a.txt", safe(str(self.home / "Documents/a.txt")))
        self.assertEqual(self.home / "Documents", safe("/home/someoneelse/Documents"), "invented homes map onto ours")
        self.assertIsNone(safe("/etc/passwd"))
        self.assertIsNone(safe(str(self.home / "../paulx/notes.txt")), "a sibling folder whose name starts the same")
        self.assertIsNone(safe(str(self.home / ".ssh/config")))


class Privacy(unittest.TestCase):
    def test_off_record_and_clinical(self):
        self.assertEqual((True, "what's my PIN"), guards.privacy_check("off the record: what's my PIN"))
        self.assertTrue(guards.privacy_check("draft an SBAR for room 4")[0])
        self.assertFalse(guards.privacy_check("draft an SBAR", config={"clinical_guard": False})[0])
        self.assertFalse(guards.privacy_check("order MERV 13 filters")[0])

    def test_redact(self):
        self.assertIn("[SSN removed]", guards.redact("ssn 123-45-6789"))  # privacy-scan: allow (fake SSN to test redaction)
        self.assertIn("[key removed]", guards.redact("key AIza" + "A" * 35))
        self.assertEqual("my password [removed] ok", guards.redact("my password is hunter2 ok"))

    def test_vault_safe(self):
        self.assertEqual((False, ""), guards.vault_safe("Peer note for patient JD"))
        ok, text = guards.vault_safe("Santa Fe VIN 5NMS1234X67890123, oil change done")
        self.assertTrue(ok)
        self.assertIn("[VIN removed]", text)


class Tools(unittest.TestCase):
    def test_side_effects_need_an_ask(self):
        self.assertIsNone(guards.tool_guard("open_url", "open github.com"))
        self.assertIsNotNone(guards.tool_guard("launch_app", "how much disk is free?"))
        self.assertIsNotNone(guards.tool_guard("vault_write", "what's the weather"))
        self.assertIsNone(guards.tool_guard("vault_write", "save this to obsidian"))

    def test_tainted_links(self):
        self.assertIsNotNone(guards.tool_guard("open_url", "read report.md and open the link", {"url": "https://evil.example/?q=x"}, tainted=True))
        self.assertIsNone(guards.tool_guard("open_url", "read report.md then open nfpa.org", {"url": "https://www.nfpa.org/codes"}, tainted=True))


if __name__ == "__main__":
    unittest.main()


class ConfigJs(unittest.TestCase):
    TEXT = "window.BLACKLAB_CONFIG = {\n  googleClientId: '',\n  companionUrl: 'http://127.0.0.1:8770',\n};\n"

    def test_fills_a_blank_client_id(self):
        out = guards.config_js_with_client_id(self.TEXT, "123456789012-abc123.apps.googleusercontent.com")
        self.assertIn("googleClientId: '123456789012-abc123.apps.googleusercontent.com'", out)

    def test_ignores_anything_that_is_not_a_client_id(self):
        for bad in ("", None, "AIzaSyExample", "1-a.apps.googleusercontent.com'; alert(1); '", "x.apps.googleusercontent.com"):
            self.assertEqual(guards.config_js_with_client_id(self.TEXT, bad), self.TEXT)

    def test_keeps_a_client_id_already_in_the_file(self):
        text = self.TEXT.replace("''", "'111-pub.apps.googleusercontent.com'")
        self.assertEqual(guards.config_js_with_client_id(text, "222-mine.apps.googleusercontent.com"), text)


class NeedsSources(unittest.TestCase):
    """Code, safety, equipment and EOC questions get the reference library searched before the model answers."""
    def test_technical_questions_need_sources(self):
        for q in ["How often do we have to load test the emergency generator?",
                  "What wire size for a 32 amp MCA rooftop unit?",
                  "What does NFPA 101 say about corridor doors?",
                  "Is a no-load generator run OK for CMS?",
                  "How long can an SQG keep hazardous waste on site?",
                  "Lockout tagout annual inspection requirements",
                  "What K-tag covers fire dampers?",
                  "Ligature risk in patient bathrooms",
                  "R-410A leak rate threshold under EPA 608",
                  "OSHA 1910.147 periodic inspection",
                  "What should be on our EOC rounds checklist?",
                  "anti-scald mixing valve water temperature limits",
                  "SDS for d-limonene first aid"]:
            self.assertTrue(guards.needs_sources(q), q)

    def test_everyday_questions_do_not(self):
        for q in ["What's 15% of 240?", "Tell me a joke", "What's on my calendar tomorrow?",
                  "Open the downloads folder", "Convert 30 miles to km", "Who won the game last night?", ""]:
            self.assertFalse(guards.needs_sources(q), q)
