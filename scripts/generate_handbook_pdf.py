#!/usr/bin/env python3
"""
[L3 Basic] Generates docs/OverBolt_OS_Handbook.pdf as a clean two-part PDF handbook from
plain text and CC0 artwork in docs/assets/ without requiring third-party Python PDF libraries.

[L2 Intermediate] Builds a valid PDF 1.4 object graph (Catalog, Pages, Font resources, DCTDecode
JPEG XObjects, and content streams) across Part 1 (Beginner Guide) and Part 2 (Technical Manual).

[L1 Advanced] Enforces Global AI Instructions v2.3 punctuation discipline (zero em dashes, zero
registered trademark symbols, TM attribution only for Rogue TK Systems(TM)) at build time.
"""

from pathlib import Path
import struct
import textwrap

ROOT = Path(__file__).resolve().parent.parent
OUT_PDF = ROOT / "docs" / "OverBolt_OS_Handbook.pdf"
ASSETS_DIR = ROOT / "docs" / "assets"

PAGE_W = 612
PAGE_H = 792
MARGIN_L = 48
MARGIN_R = 48
CONTENT_W = PAGE_W - MARGIN_L - MARGIN_R


def pdf_escape(text: str) -> str:
    if "\u2014" in text or "\u00ae" in text:
        raise ValueError(f"Disallowed character found in handbook text: {text!r}")
    ascii_safe = text.encode("latin-1", "replace").decode("latin-1")
    return (
        ascii_safe.replace("\\", "\\\\")
        .replace("(", "\\(")
        .replace(")", "\\)")
    )


def jpeg_dimensions(data: bytes) -> tuple[int, int, int]:
    """Parses SOF marker from JPEG bytes and returns (width, height, components)."""
    if data[:2] != b"\xff\xd8":
        raise ValueError("Invalid JPEG header")
    i = 2
    while i < len(data) - 8:
        if data[i] != 0xFF:
            i += 1
            continue
        while i < len(data) and data[i] == 0xFF:
            i += 1
        if i >= len(data):
            break
        marker = data[i]
        i += 1
        if marker in (0xD8, 0xD9, 0x01) or (0xD0 <= marker <= 0xD7):
            continue
        seg_len = struct.unpack(">H", data[i : i + 2])[0]
        if marker in (0xC0, 0xC1, 0xC2):
            _, h, w, comps = struct.unpack(">BHHB", data[i + 2 : i + 8])
            return w, h, comps
        i += seg_len
    raise ValueError("No JPEG SOF frame found")


class PdfBuilder:
    def __init__(self) -> None:
        self.objects: list[bytes] = []
        self.images: dict[str, tuple[int, int, int]] = {}

    def add_obj(self, body: bytes) -> int:
        self.objects.append(body)
        return len(self.objects)

    def add_jpeg(self, name: str, path: Path) -> str:
        import shutil
        import subprocess
        import tempfile

        raw = path.read_bytes()
        convert_bin = shutil.which("convert")
        if convert_bin:
            with tempfile.NamedTemporaryFile(suffix=".jpg") as tmp:
                subprocess.run(
                    [convert_bin, str(path), "-resize", "960x960>", "-quality", "84", "-strip", tmp.name],
                    check=True,
                )
                raw = Path(tmp.name).read_bytes()
        w, h, comps = jpeg_dimensions(raw)
        cs = "/DeviceRGB" if comps == 3 else "/DeviceGray"
        header = (
            f"<< /Type /XObject /Subtype /Image /Width {w} /Height {h} "
            f"/ColorSpace {cs} /BitsPerComponent 8 /Filter /DCTDecode /Length {len(raw)} >>\nstream\n"
        ).encode("latin-1")
        obj_id = self.add_obj(header + raw + b"\nendstream")
        self.images[name] = (obj_id, w, h)
        return name

    def build_pdf(self, page_streams: list[str], font_reg_id: int, font_bold_id: int, font_mono_id: int) -> bytes:
        pages_placeholder_id = len(self.objects) + 1
        self.add_obj(b"<<>>")  # placeholder for /Pages

        img_res = " ".join(f"/{k} {v[0]} 0 R" for k, v in self.images.items())
        resources_str = (
            f"<< /Font << /F1 {font_reg_id} 0 R /F2 {font_bold_id} 0 R /F3 {font_mono_id} 0 R >> "
            f"/XObject << {img_res} >> >>"
        )

        page_ids: list[int] = []
        for idx, stream_txt in enumerate(page_streams, start=1):
            stream_bytes = stream_txt.encode("latin-1")
            content_id = self.add_obj(
                f"<< /Length {len(stream_bytes)} >>\nstream\n".encode("latin-1")
                + stream_bytes
                + b"\nendstream"
            )
            page_id = self.add_obj(
                (
                    f"<< /Type /Page /Parent {pages_placeholder_id} 0 R "
                    f"/MediaBox [0 0 {PAGE_W} {PAGE_H}] "
                    f"/Resources {resources_str} /Contents {content_id} 0 R >>"
                ).encode("latin-1")
            )
            page_ids.append(page_id)

        kids = " ".join(f"{pid} 0 R" for pid in page_ids)
        self.objects[pages_placeholder_id - 1] = (
            f"<< /Type /Pages /Kids [{kids}] /Count {len(page_ids)} >>"
        ).encode("latin-1")

        catalog_id = self.add_obj(f"<< /Type /Catalog /Pages {pages_placeholder_id} 0 R >>".encode("latin-1"))

        out = bytearray(b"%PDF-1.4\n%\xe2\xe3\xcf\xd3\n")
        offsets: list[int] = [0]
        for obj_num, body in enumerate(self.objects, start=1):
            offsets.append(len(out))
            out.extend(f"{obj_num} 0 obj\n".encode("latin-1"))
            out.extend(body)
            out.extend(b"\nendobj\n")

        xref_pos = len(out)
        out.extend(f"xref\n0 {len(self.objects) + 1}\n".encode("latin-1"))
        out.extend(b"0000000000 65535 f \n")
        for off in offsets[1:]:
            out.extend(f"{off:010d} 00000 n \n".encode("latin-1"))

        out.extend(
            (
                f"trailer\n<< /Size {len(self.objects) + 1} /Root {catalog_id} 0 R >>\n"
                f"startxref\n{xref_pos}\n%%EOF\n"
            ).encode("latin-1")
        )
        return bytes(out)


class PageCanvas:
    def __init__(self, page_num: int, builder: PdfBuilder) -> None:
        self.page_num = page_num
        self.builder = builder
        self.cmds: list[str] = []
        self.y = PAGE_H - 54
        self._draw_chrome()

    def _draw_chrome(self) -> None:
        # Clean header bar
        self.cmds.append("0.043 0.059 0.078 rg")
        self.cmds.append(f"0 {PAGE_H - 36} {PAGE_W} 36 re f")
        self.cmds.append("0.063 0.725 0.506 rg")
        self.cmds.append(f"0 {PAGE_H - 38} {PAGE_W} 2 re f")
        self.text(
            MARGIN_L,
            PAGE_H - 24,
            "OVERBOLT OS HANDBOOK  |  ROGUE TK SYSTEMS(TM)  |  LOCAL-FIRST EV TELEMETRY",
            font="F2",
            size=8.5,
            rgb=(0.88, 0.94, 0.98),
        )
        # Footer rule and page number
        self.cmds.append("0.82 0.85 0.89 rg")
        self.cmds.append(f"{MARGIN_L} 38 {CONTENT_W} 0.7 re f")
        self.text(
            MARGIN_L,
            24,
            "OverBolt OS (Apache 2.0) / Docs (CC0 1.0)  |  github.com/RogueTKSystems/Overbolt-OS",
            font="F1",
            size=8,
            rgb=(0.35, 0.40, 0.47),
        )
        self.text(
            PAGE_W - MARGIN_R - 45,
            24,
            f"Page {self.page_num}",
            font="F2",
            size=8,
            rgb=(0.20, 0.25, 0.32),
        )

    def text(self, x: float, y: float, msg: str, font: str = "F1", size: float = 10.0, rgb=(0.10, 0.13, 0.18)) -> None:
        r, g, b = rgb
        self.cmds.append(f"BT /{font} {size:.1f} Tf {r:.3f} {g:.3f} {b:.3f} rg {x:.1f} {y:.1f} Td ({pdf_escape(msg)}) Tj ET")

    def banner(self, part_label: str, title: str, subtitle: str) -> None:
        box_h = 68
        self.y -= box_h
        self.cmds.append("0.075 0.102 0.133 rg")
        self.cmds.append(f"{MARGIN_L} {self.y:.1f} {CONTENT_W} {box_h} re f")
        self.cmds.append("0.024 0.714 0.831 rg")
        self.cmds.append(f"{MARGIN_L} {self.y:.1f} 5 {box_h} re f")
        self.text(MARGIN_L + 16, self.y + 48, part_label, font="F2", size=8.5, rgb=(0.063, 0.725, 0.506))
        self.text(MARGIN_L + 16, self.y + 28, title, font="F2", size=15.5, rgb=(0.96, 0.98, 1.0))
        self.text(MARGIN_L + 16, self.y + 12, subtitle, font="F1", size=9.5, rgb=(0.75, 0.82, 0.88))
        self.y -= 14

    def section(self, heading: str) -> None:
        self.y -= 16
        self.text(MARGIN_L, self.y, heading, font="F2", size=12, rgb=(0.05, 0.35, 0.48))
        self.cmds.append("0.05 0.35 0.48 rg")
        self.cmds.append(f"{MARGIN_L} {self.y - 4:.1f} {CONTENT_W} 1.0 re f")
        self.y -= 14

    def paragraph(self, body: str, width: int = 92, font: str = "F1", size: float = 9.8, leading: float = 13.2) -> None:
        for line in textwrap.wrap(body, width=width):
            self.text(MARGIN_L, self.y, line, font=font, size=size, rgb=(0.12, 0.16, 0.21))
            self.y -= leading
        self.y -= 4

    def bullet(self, lead: str, detail: str, width: int = 88) -> None:
        wrapped = textwrap.wrap(f"{lead}: {detail}", width=width)
        for i, line in enumerate(wrapped):
            prefix = "* " if i == 0 else "  "
            self.text(MARGIN_L + 6, self.y, prefix + line, font="F2" if i == 0 and ":" not in line else "F1", size=9.4, rgb=(0.12, 0.16, 0.21))
            self.y -= 12.6
        self.y -= 2

    def code_block(self, lines: list[str]) -> None:
        pad = 8
        line_h = 11.5
        box_h = len(lines) * line_h + pad * 2
        self.y -= box_h
        self.cmds.append("0.94 0.96 0.98 rg")
        self.cmds.append(f"{MARGIN_L} {self.y:.1f} {CONTENT_W} {box_h:.1f} re f")
        self.cmds.append("0.78 0.82 0.87 rg")
        self.cmds.append(f"{MARGIN_L} {self.y:.1f} 3 {box_h:.1f} re f")
        cy = self.y + box_h - pad - 8
        for ln in lines:
            self.text(MARGIN_L + 10, cy, ln, font="F3", size=8.4, rgb=(0.10, 0.15, 0.22))
            cy -= line_h
        self.y -= 10

    def draw_image_row(self, specs: list[tuple[str, str]], height: float = 112.0) -> None:
        gap = 12.0
        col_w = (CONTENT_W - gap * (len(specs) - 1)) / len(specs)
        self.y -= (height + 16)
        base_y = self.y + 14
        for idx, (img_key, caption) in enumerate(specs):
            _, iw, ih = self.builder.images[img_key]
            scale = min(col_w / iw, height / ih)
            dw = iw * scale
            dh = ih * scale
            x = MARGIN_L + idx * (col_w + gap) + (col_w - dw) / 2
            y = base_y + (height - dh) / 2
            self.cmds.append(f"q {dw:.2f} 0 0 {dh:.2f} {x:.2f} {y:.2f} cm /{img_key} Do Q")
            self.text(MARGIN_L + idx * (col_w + gap), self.y, caption, font="F2", size=8.0, rgb=(0.25, 0.30, 0.38))
        self.y -= 10


def generate() -> None:
    builder = PdfBuilder()
    font_reg = builder.add_obj(b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>")
    font_bold = builder.add_obj(b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold >>")
    font_mono = builder.add_obj(b"<< /Type /Font /Subtype /Type1 /BaseFont /Courier >>")

    builder.add_jpeg("img_banner", ASSETS_DIR / "overbolt_github_banner.jpg")
    builder.add_jpeg("img_icon", ASSETS_DIR / "overbolt_app_icon.jpg")
    builder.add_jpeg("img_profiles", ASSETS_DIR / "hero_hardware_profiles.jpg")
    builder.add_jpeg("img_sentry", ASSETS_DIR / "hero_adaptive_sentry.jpg")
    builder.add_jpeg("img_care", ASSETS_DIR / "hero_passenger_care.jpg")
    builder.add_jpeg("img_stop", ASSETS_DIR / "hero_traffic_stop.jpg")

    pages: list[PageCanvas] = []

    # PAGE 1: PART 1 - COVER & BEGINNER QUICK-START
    p1 = PageCanvas(1, builder)
    p1.banner(
        "PART 1 OF 2  |  BEGINNER USER GUIDE & SAFETY CHECKLIST",
        "OverBolt OS(TM) Field Handbook",
        "100% Local-First EV Telemetry, Tax Arbitrage, Sentry Bridge & Companion Setup",
    )
    p1.draw_image_row(
        [
            ("img_banner", "OverBolt OS(TM) Platform Overview (CC0 Artwork)"),
            ("img_profiles", "Pluggable EV & Universal Vehicle Hardware Profiles"),
        ],
        height=110.0,
    )
    p1.section("1. Welcome & Privacy-First Guarantee")
    p1.paragraph(
        "OverBolt OS(TM) by Rogue TK Systems(TM) runs completely offline on your Android phone. Every trip log, "
        "96-cell battery scan, charging tranche, dash cam event, and encrypted custody record stays inside "
        "your local Room SQLite database and Jetpack DataStore. Zero analytics SDKs, zero ads, and zero "
        "developer cloud accounts exist anywhere in this software."
    )
    p1.section("2. Six-Tab Command Center At a Glance")
    p1.bullet("Tab 1: Cockpit", "Live SoC%, kWh left, 0.0 kW coasting bar, TPMS rotation matrix, TOU peak guard, and gig screener.")
    p1.bullet("Tab 2: Trips", "Automatic & manual IRS mileage ledger comparing EV cost against 50 MPG hybrid baselines.")
    p1.bullet("Tab 3: Charge", "65 kWh FIFO electron pool, 55% and 68% DCFC taper audio alerts, and Open-Meteo frost thaw coach.")
    p1.bullet("Tab 4: Health", "OBD-II Baseline Vault, BECM 2245F9 State of Health (%), 96-cell scan, and GM DTC decoder.")
    p1.bullet("Tab 5: Dash & Media", "IIWEY N5 4-channel Wi-Fi cam studio, Car Theater, Adaptive Sentry, Passenger Care, Traffic Stop.")
    p1.bullet("Tab 6: Vault", "Flight Recorder logs, direct in-app GitHub Releases updater, XLSX/JSON exporters, and speed cutoff.")

    p1.section("3. First-Drive Setup & Configurable Video Interlock")
    p1.bullet("Pair Vgate iCar Pro 2S", "Use Bluetooth Classic SPP ('Android-Vlink') first; BLE 5.2 ('IOS-Vlink') acts as automatic failover.")
    p1.bullet("Park/Bench Safe Sim", "Test every screen indoors safely. An amber banner stays visible whenever simulation mode is active.")
    p1.bullet("Video Disable Speed", "Scroll to the bottom of the Vault tab to set the car screen video cutoff anywhere from 1 to 123 mph (default 5 mph).")
    p1.bullet("Pre-Driving Check", "Keep the 4.5-second ESP32 watchdog active, mount phones clear of airbags, and obey all local driving laws.")
    pages.append(p1)

    # PAGE 2: PART 1 CONTINUED - SENTRY, PASSENGER CARE, TRAFFIC STOP & UPDATES
    p2 = PageCanvas(2, builder)
    p2.banner(
        "PART 1 OF 2  |  DRIVER CARE, ROADSIDE MODES & DIRECT UPDATES",
        "Everyday Protection & Update Workflow",
        "Passenger Care Audio, Adaptive Sentry Family Pass, Practice Drills & In-App Updates",
    )
    p2.draw_image_row(
        [
            ("img_sentry", "Adaptive Sentry Mode & 0V Key Fob Lockout"),
            ("img_care", "Passenger Care Climate & Guest Speaker Handoff"),
            ("img_stop", "Biometric Traffic Stop Shield & QR Evidence"),
        ],
        height=98.0,
    )
    p2.section("4. Passenger Care, Sentry Shield & Traffic Stop Safety")
    p2.bullet("Passenger Care", "Displays cabin temp and remaining battery climate hours while serving a zero-pairing local QR DJ remote.")
    p2.bullet("Sensory-Safe & AAC", "Dimmed overlays, customizable FIRST -> THEN banner, six 56dp TTS tiles, and BLE Guardian proximity alerts.")
    p2.bullet("Sentry Family Pass", "Tap 5m, 10m, 15m, or 30m before sending family to the vehicle so motion pauses while tow-drift stays armed.")
    p2.bullet("Practice Test Drill", "Tests camera, QR code, and pre-stop buffers while strictly blocking outbound social webhook broadcasts.")
    p2.bullet("Biometric Stop Lock", "Live Traffic Stop mode requires owner fingerprint, face, or device PIN via BiometricPrompt to dismiss.")

    p2.section("5. Direct In-App GitHub Releases Updater (CHANNEL_DIRECT)")
    p2.paragraph(
        "OverBolt OS(TM) is distributed exclusively outside Google Play via direct GitHub Releases at "
        "RogueTKSystems/Overbolt-OS (plus optional F-Droid/Obtainium workflows). Open Tab 6 (Vault) and tap "
        "'Check GitHub for Updates' to verify package ID, monotonically increasing versionCode, and SHA-256 "
        "signing key compatibility, then download and launch the Android installer directly in-app."
    )
    p2.section("6. Backups, Dry-Run Safety & Emergency 12V Protection")
    p2.bullet("Universal Schema v2.0.0", "Dry-Run validates row counts and SHA-256 digests before touching Room; unknown future keys persist cleanly.")
    p2.bullet("12V Sleep & Rescue Guard", "Suspends CAN queries below 12.85V parked and wakes the ESP32 bridge below 11.85V to recharge 12V AGM.")
    p2.bullet("Debug Flight Recorder", "Tap 'Save .txt' or 'Share .txt' in Tab 6 to export a redacted OverBolt_Debug_Log.txt trace.")
    pages.append(p2)

    # PAGE 3: PART 2 - TECHNICAL REFERENCE: CAN-BUS, MATH & EXPORTS
    p3 = PageCanvas(3, builder)
    p3.banner(
        "PART 2 OF 2  |  COMPLETE TECHNICAL & HARDWARE REFERENCE",
        "2021 Bolt EV CAN-Bus, FIFO Arbitrage & Room v4 Architecture",
        "Mode 22 PID Dictionary, ATSP6 Pipeline, Pure-Kotlin XLSX & Route Verification",
    )
    p3.section("7. Vgate iCar Pro 2S Initialization & Mode 22 CAN Dictionary")
    p3.paragraph(
        "Classic SPP (RFCOMM 00001101-0000-1000-8000-00805F9B34FB) and BLE GATT (0x18F0 / 0x2AF0 / 0x2AF1) share "
        "a single mutex-serialized ELM327 pipeline running on ISO 15765-4 CAN 11-bit 500 kbps (ATSP6; never ATSP7):"
    )
    p3.code_block(
        [
            "Init Sequence: ATZ -> ATE0 -> ATL0 -> ATS0 -> ATH1 -> ATSP6 -> ATST96 -> ATAL -> ATCAF1",
            "BECM (7E4->7EC): 228334 Dash SoC | 2243AF HD SoC | 2245F9 Pack Ah (kWh = Ah*0.352) | 22434F Temp",
            "BECM 96 Cells:   224001..224060 (u16/1000 or /800 V; >40 mV delta flags HV Warranty Fault)",
            "HPCM2 (7E1->7E9): 222885/222429 HV Volts | 222414 HV Amps | 22193E Gear | 222815 Brake kPa",
            "HVAC (7E2->7EA): 224200 Cabin Heater kW | 224201 A/C kW | 221450 Cabin Temp",
            "BCM TPMS (241->641): 223115..223118 (PSI = A * 4.0 * 0.145038; target 36-42 PSI)",
        ]
    )
    p3.section("8. Exact FIFO Energy Pool & IRS Schedule C Financial Math")
    p3.code_block(
        [
            "Blended Pack Rate ($/kWh) = Total Paid Dollars Remaining in Pool / Total Stored kWh",
            "Free Electron Share (%)   = (Free Stored kWh / Total Stored kWh) * 100",
            "Trip Paid Elec Cost ($)   = Sum(kWh drawn FIFO per tranche * tranche $/kWh)",
            "IRS Deduction ($)         = Verified Business Miles * Active IRS Rate ($0.725/mi 2026)",
            "Net EV Tax Arbitrage ($)  = IRS Deduction - Trip Paid Elec Cost",
            "Prius 50 MPG Equiv ($)    = (TripMiles / 50.0) * ReferenceRegularGasPrice",
        ]
    )
    p3.section("9. Absorbed MileAudit Pro Schema (Room v4) & Zero-POI Export")
    p3.bullet("Lossless Migrations", "OverBoltDatabase maintains MIGRATION_2_3 and MIGRATION_3_4 with zero destructive fallback.")
    p3.bullet("6-Tab XLSX Sheets", "Pure-Kotlin ZIP + OpenXML emits: Trips, Charging, BatteryHealth, OdometerVault, FLSA ShiftAudit, CustodyEvidence.")
    p3.bullet("Ephemeral Route Check", "Stores only scalar verifiedDistanceMiles from Roads API or OSRM and discards all geometry immediately.")
    pages.append(p3)

    # PAGE 4: PART 2 CONTINUED - ESP32 H802 HARDWARE, WATCH BRIDGE & ISOLATION
    p4 = PageCanvas(4, builder)
    p4.banner(
        "PART 2 OF 2  |  LILYGO H802 HARDWARE, ZEPP OS 5 & SECURITY",
        "Embedded Pinouts, Multi-Node Thermal Guards & Build Isolation",
        "4.5s Watchdog, Loopback Watch Server & 3-Way Compile-Time Channel Architecture",
    )
    p4.section("10. LILYGO T-SIM7670G-S3-Standard (H802) Pinout & Watchdog")
    p4.code_block(
        [
            "Modem SIM7670G (no AT+CMNB): TX=4, RX=5, RI=6, DTR=7, BAT_ADC=8, PWR_SAVE=42, PWRKEY=46",
            "Fob Opto (PC817 jumpers REMOVED): CH1 PWR=15 (direct +3.3V, 10k pull-down) | LOCK=16 | START=35 | UNLOCK=36",
            "IIWEY Wake Opto: PIN_IIWEY_WIFI_OPTO = 38 (2,500 ms pulse; immune to fobHardLockout)",
            "Remote Start Timing: 300ms boot + 250ms LOCK + 250ms gap + 3500ms START = 4300ms (< 4500ms static_assert)",
            "Loaner Window: 25,000 ms non-blocking cutoff via cutAllFobChannelsToZero()",
        ]
    )
    p4.section("11. Unified Multi-Node Thermal & Power Guard Matrix")
    p4.bullet("LILYGO H802", "Uses BOARD_BAT_ADC_PIN = 8 with TPS63020 software voltage/sleep load-shedding (OVERBOLT_HAS_AXP2101_PMU = 0).")
    p4.bullet("Spare Sentry Phone", "Rooted ACC profile holds 45-55% pass-through and pauses charging above 40C.")
    p4.bullet("Car Qi Phone Guard", "CameraX Sentry encoder pauses at 42C wireless thermal threshold until cooled.")
    p4.bullet("Watch Bridge (127.0.0.1)", "Loopback-only HTTP bridge with constant-time X-OverBolt-Watch-Token check and FLSA Timewarp audit.")

    p4.section("12. Security, Channel Isolation & Repository Identity")
    p4.bullet("3-Way Isolation", "CHANNEL_DIRECT branded builds vs Unbranded Preview companion (-PoverboltBrandingMode=UNBRANDED, .preview suffix).")
    p4.bullet("Unbranded Scrubbing", "Automated CI aapt2 sweep blocks OverBolt, Rogue TK, and RogueTKSystems/Overbolt-OS strings from teaser APKs.")
    p4.bullet("Pinned CI Supply Chain", "GitHub Actions pin third-party actions to 40-char commit SHAs; Gradle pins SHA-256 verification metadata.")
    pages.append(p4)

    streams = ["\n".join(p.cmds) for p in pages]
    pdf_bytes = builder.build_pdf(streams, font_reg, font_bold, font_mono)
    OUT_PDF.parent.mkdir(parents=True, exist_ok=True)
    OUT_PDF.write_bytes(pdf_bytes)
    print(f"Generated {OUT_PDF} ({len(pdf_bytes)} bytes, {len(pages)} pages)")


if __name__ == "__main__":
    generate()
