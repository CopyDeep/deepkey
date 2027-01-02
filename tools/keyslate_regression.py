#!/usr/bin/env python3
"""Fast real-device IME protocol & interaction regression suite for DeepKey via KeySlate.

Requires KeySlate v1.0+ (Protocol v1.0, https://github.com/CopyDeep/keyslate) installed
on a connected unlocked arm64-v8a device with DeepKey active, English + Chinese Full
Pinyin + Chinese 9-Key (T9) enabled, and default 100% portrait key height. Bottom spacing
and gesture vs. 3-button navigation offsets are calibrated automatically from
`imeBottomInsetPx`.

Uses KeySlate's on-demand SO_PEERCRED + token-authenticated LocalServerSocket fast RPC
bridge (`with client.fast_session():`) and `batch` RPC (falling back transparently to
`adb shell content call` on older KeySlate builds).

Usage:
    python tools/keyslate_regression.py --keyslate-dir ../keyslate
    KEYSLATE_DIR=/path/to/keyslate python tools/keyslate_regression.py
    python tools/keyslate_regression.py --screenshots out/ --report report.json
"""

from __future__ import annotations

import argparse
import json
import os
import pathlib
import subprocess
import sys
import time
from typing import Any, Callable, Dict, List, Optional, Tuple


def _resolve_keyslate_root(explicit: Optional[str]) -> pathlib.Path:
    candidates: List[pathlib.Path] = []
    if explicit:
        candidates.append(pathlib.Path(explicit))
    env_dir = os.environ.get("KEYSLATE_DIR")
    if env_dir:
        candidates.append(pathlib.Path(env_dir))
    repo_root = pathlib.Path(__file__).resolve().parents[1]
    candidates.append(repo_root.parent / "keyslate")
    candidates.extend(sorted(p for p in repo_root.parent.glob("keyslate*") if p.is_dir()))
    for cand in candidates:
        if (cand / "tools" / "keyslate_driver.py").is_file():
            return cand
    raise SystemExit(
        "Unable to locate keyslate_driver.py. Clone https://github.com/CopyDeep/keyslate "
        "and pass --keyslate-dir <path> or set KEYSLATE_DIR."
    )


class DeepKeyGeom:
    """Portrait QWERTY key center coordinates anchored to screen bottom (440pt reference)."""

    REF_W = 440.0
    BOTTOM_AREA_PT = 80.0
    KEY_H_PT = 45.0
    ROW_PITCH_PT = 56.0
    KEY_AREA_H_PT = 213.0
    BAR_H_PT = 53.0

    def __init__(self, screen_w: int, screen_h: int, bottom_area_px: Optional[float] = None) -> None:
        self.w = screen_w
        self.h = screen_h
        self.scale = screen_w / self.REF_W
        self.bottom_area_px = (
            float(bottom_area_px)
            if bottom_area_px is not None and bottom_area_px >= 0.0
            else self.BOTTOM_AREA_PT * self.scale
        )

    def calibrate_from_ime_inset(self, ime_bottom_inset_px: int) -> None:
        """Align vertical anchor with live IME height (gesture or 3-button nav, any bottom spacing)."""
        if ime_bottom_inset_px <= 0:
            return
        candidate = float(ime_bottom_inset_px) - (self.BAR_H_PT + self.KEY_AREA_H_PT) * self.scale
        if 0.0 <= candidate <= self.h * 0.35:
            self.bottom_area_px = candidate

    def _row_cy(self, row: int) -> int:
        key_offset_px = ((3 - row) * self.ROW_PITCH_PT + self.KEY_H_PT * 0.5) * self.scale
        return int(round(self.h - (self.bottom_area_px + key_offset_px)))

    def key_xy(self, key: str) -> Tuple[int, int]:
        k = key.lower()
        row0 = "qwertyuiop"
        row1 = "asdfghjkl"
        row2 = "zxcvbnm"
        if k in row0:
            i = row0.index(k)
            return int(round((4.0 + i * 43.8 + 18.9) * self.scale)), self._row_cy(0)
        if k in row1:
            i = row1.index(k)
            return int(round((25.9 + i * 43.8 + 18.9) * self.scale)), self._row_cy(1)
        if k in row2:
            i = row2.index(k)
            return int(round((71.0 + i * 43.7 + 18.9) * self.scale)), self._row_cy(2)
        if k == "shift":
            return int(round((4.0 + 24.15) * self.scale)), self._row_cy(2)
        if k == "delete":
            return int(round((387.7 + 24.15) * self.scale)), self._row_cy(2)
        if k in ("123", "abc"):
            return int(round((4.0 + 25.0) * self.scale)), self._row_cy(3)
        if k == "globe":
            return int(round((59.7 + 24.85) * self.scale)), self._row_cy(3)
        if k == "space":
            return int(round((114.3 + 106.35) * self.scale)), self._row_cy(3)
        if k == "return":
            return int(round((332.7 + 51.65) * self.scale)), self._row_cy(3)
        if k == "cand0":
            cand_offset_px = (self.KEY_AREA_H_PT + self.BAR_H_PT * 0.5) * self.scale
            return int(round(24.0 * self.scale)), int(round(self.h - (self.bottom_area_px + cand_offset_px)))
        raise ValueError(f"Unknown key: {key}")


class T9Geom:
    """Portrait Chinese T9 (9-key) key centers anchored to screen bottom (440pt reference)."""

    REF_W = 440.0
    PINYIN_BAR_H_PT = 32.0
    CANDIDATE_BAR_H_PT = 51.0
    KEY_H_PT = 50.0
    ROW_PITCH_PT = 55.67
    KEY_AREA_H_PT = 217.0
    BOTTOM_AREA_PT = 78.0
    OUTER_MARGIN_PT = 3.0
    COL_WIDTH_PT = 82.0
    COL_GAP_PT = 6.0
    COL_PITCH_PT = 88.0
    DOUBLE_COL_WIDTH_PT = 170.0

    def __init__(self, screen_w: int, screen_h: int, bottom_area_px: Optional[float] = None) -> None:
        self.w = screen_w
        self.h = screen_h
        self.scale = screen_w / self.REF_W
        self.bottom_area_px = (
            float(bottom_area_px)
            if bottom_area_px is not None and bottom_area_px >= 0.0
            else self.BOTTOM_AREA_PT * self.scale
        )

    def calibrate_from_ime_inset(self, ime_bottom_inset_px: int) -> None:
        if ime_bottom_inset_px <= 0:
            return
        fixed_top = (
            self.PINYIN_BAR_H_PT + self.CANDIDATE_BAR_H_PT + self.KEY_AREA_H_PT
        ) * self.scale
        candidate = float(ime_bottom_inset_px) - fixed_top
        if 0.0 <= candidate <= self.h * 0.35:
            self.bottom_area_px = candidate

    def _row_cy(self, row: int, row_span: int = 1) -> int:
        bottom_row = row + row_span - 1
        offset_px = ((3 - bottom_row) * self.ROW_PITCH_PT + self.KEY_H_PT * 0.5) * self.scale
        return int(round(self.h - (self.bottom_area_px + offset_px)))

    def _col_cx(self, col: int, col_span: int = 1) -> int:
        width = self.DOUBLE_COL_WIDTH_PT if col_span == 2 else self.COL_WIDTH_PT
        x_ref = self.OUTER_MARGIN_PT + col * self.COL_PITCH_PT + width * 0.5
        return int(round(x_ref * self.scale))

    def key_xy(self, key: str) -> Tuple[int, int]:
        k = key.lower()
        digit_pos = {
            "2": (2, 0),
            "3": (3, 0),
            "4": (1, 1),
            "5": (2, 1),
            "6": (3, 1),
            "7": (1, 2),
            "8": (2, 2),
            "9": (3, 2),
        }
        if k in digit_pos:
            col, row = digit_pos[k]
            return self._col_cx(col), self._row_cy(row)
        if k == "delete":
            return self._col_cx(4), self._row_cy(0)
        if k in ("delimiter", "kaomoji"):
            return self._col_cx(4), self._row_cy(1)
        if k == "space":
            return self._col_cx(2, col_span=2), self._row_cy(3)
        if k == "return":
            return self._col_cx(4), self._row_cy(2, row_span=2)
        if k in ("globe", "language"):
            return self._col_cx(0), self._row_cy(2, row_span=2)
        if k in ("select_pinyin", "pinyin"):
            return self._col_cx(1), self._row_cy(3)
        if k == "punct":
            return self._col_cx(1), self._row_cy(0)
        if k in ("123", "abc"):
            return self._col_cx(0), self._row_cy(0)
        if k in ("cand0", "cand1"):
            x_pt = 24.0 if k == "cand0" else 80.0
            # Anchor to calibrated bottom spacing rather than the default constant.
            y = self.h - (
                self.bottom_area_px + (self.KEY_AREA_H_PT + self.CANDIDATE_BAR_H_PT * 0.5) * self.scale
            )
            return int(round(x_pt * self.scale)), int(round(y))
        if k == "pinyin0":
            y = self.h - (
                self.bottom_area_px
                + (self.KEY_AREA_H_PT + self.CANDIDATE_BAR_H_PT + self.PINYIN_BAR_H_PT * 0.5) * self.scale
            )
            return int(round(22.0 * self.scale)), int(round(y))
        raise ValueError(f"Unknown T9 key: {key}")


class DeepKeyRegressionRunner:
    def __init__(self, client: Any, screenshot_dir: Optional[pathlib.Path] = None) -> None:
        self.client = client
        self.screenshot_dir = screenshot_dir
        if self.screenshot_dir is not None:
            self.screenshot_dir.mkdir(parents=True, exist_ok=True)
        self.ping = self.client.ensure_ready()
        if int(self.ping["screenWidthPx"]) > int(self.ping["screenHeightPx"]):
            self.client.set_orientation("portrait")
            time.sleep(0.50)
            self.ping = self.client.ensure_ready()
        self.qwerty_geom = DeepKeyGeom(self.ping["screenWidthPx"], self.ping["screenHeightPx"])
        self.t9_geom = T9Geom(self.ping["screenWidthPx"], self.ping["screenHeightPx"])
        self.layout = "qwerty"
        self.geom: Any = self.qwerty_geom
        self.results: List[Dict[str, Any]] = []
        self.current_chinese: Optional[bool] = None
        self._last_field_id: Optional[str] = None
        # Clear clipboard first so no floating paste capsule inflates baseline IME inset.
        try:
            self.client.set_clipboard(clear=True)
        except Exception:
            pass
        detected_layout, detected_chinese, detected_inset = self._probe_layout_and_language()
        self._set_active_geometry(detected_layout, detected_inset)
        self.current_chinese = detected_chinese

    def maybe_screencap(self, name: str) -> None:
        if self.screenshot_dir is not None:
            self.client.screencap(str(self.screenshot_dir / name))

    def tap_seq(self, keys: List[str], sleep_between: float = 0.0, settle_s: float = 0.12) -> None:
        points = [self.geom.key_xy(k) for k in keys]
        self.client.tap_batch(points, sleep_between_s=sleep_between)
        if settle_s > 0:
            time.sleep(settle_s)

    def tap_key(self, key: str, settle_s: float = 0.12) -> None:
        self.tap_seq([key], settle_s=settle_s)

    def type_keys(self, text: str, settle_s: float = 0.16) -> None:
        seq = ["space" if ch == " " else ch for ch in text]
        self.tap_seq(seq, settle_s=settle_s)

    def trackpad_drag_space(self, dx_px: int, hold_s: float = 0.50, steps: int = 8) -> None:
        sx, sy = self.geom.key_xy("space")
        cmds = [f"cmd input motionevent DOWN {sx} {sy}", f"sleep {hold_s:.2f}"]
        for s in range(1, steps + 1):
            nx = int(round(sx + dx_px * s / steps))
            cmds.append(f"cmd input motionevent MOVE {nx} {sy}")
            cmds.append("sleep 0.02")
        cmds.append(f"cmd input motionevent UP {int(round(sx + dx_px))} {sy}")
        self.client.run_input_commands(cmds)
        time.sleep(0.22)

    @staticmethod
    def _may_change_bar_height(field_id: str) -> bool:
        return (
            "password" in field_id
            or "phonetic" in field_id
            or field_id.startswith("number_")
            or field_id.startswith("phone_")
            or field_id.startswith("datetime_")
            or field_id in (
                "edge_otp_6",
                "edge_type_null",
                "edge_unknown_class",
                "edge_classless_no_suggestions",
                "behavior_raw_terminal_strict",
                "behavior_termux_empty_echo",
            )
        )

    def prep(self, field_id: str, **kwargs: Any) -> Dict[str, Any]:
        prev_field = self._last_field_id
        self._last_field_id = field_id
        kwargs.setdefault("focus", True)
        kwargs.setdefault("show_ime", True)
        kwargs.setdefault("wait_for_ic", True)
        kwargs.setdefault("timeout_ms", 4000)
        st = self.client.prepare_case(field_id=field_id, **kwargs)
        if not st.get("geometry", {}).get("imeVisible"):
            st = self.client.wait_for(ime_visible=True, timeout_ms=3000)
        # When switching across fields that toggle the 53pt suggestion bar
        # (1000px <-> 870px, e.g. password/number/phonetic/raw-null), wait briefly
        # for WindowManager to commit the resized IME frame before fast taps.
        if prev_field is not None and prev_field != field_id and (
            self._may_change_bar_height(prev_field) or self._may_change_bar_height(field_id)
        ):
            time.sleep(0.24)
            st = self.client.get_state(include_events=False)
        return st

    def _set_active_geometry(self, layout: str, ime_bottom_inset_px: int) -> None:
        self.layout = layout
        self.geom = self.t9_geom if layout == "t9" else self.qwerty_geom
        if ime_bottom_inset_px > 0:
            self.geom.calibrate_from_ime_inset(ime_bottom_inset_px)

    def _probe_layout_and_language(self) -> Tuple[str, bool, int]:
        """Detect active layout (QWERTY/T9) and language via an IME-top-relative probe.

        The QWERTY `n` center falls on T9 key `6` in the 9-key grid, so one tap
        distinguishes both layouts without assuming the configurable bottom spacing.
        """
        st = self.prep("text_multiline_default")
        geom = st.get("geometry", {})
        w = int(geom.get("screenWidthPx") or self.ping["screenWidthPx"])
        h = int(geom.get("screenHeightPx") or self.ping["screenHeightPx"])
        inset = int(geom.get("imeBottomInsetPx") or 0)
        scale = w / DeepKeyGeom.REF_W
        top = h - inset
        # QWERTY 'n': x=308.4pt, y = barH(53) + row2*56 + keyH/2(22.5) from IME top.
        self.client.tap(int(round(308.4 * scale)), int(round(top + 187.5 * scale)))
        time.sleep(0.16)
        ed = self.client.get_state(include_events=False)["editor"]
        composing = str(ed.get("composingText") or "")
        text = str(ed.get("text") or "")
        qwerty_probe = composing == "n" or (not ed.get("hasComposing") and text.lower() == "n")
        try:
            self.client.clear(reset_events=True)
        except Exception:
            pass
        if qwerty_probe:
            chinese = bool(ed.get("hasComposing")) and composing == "n"
            return "qwerty", chinese, inset
        return "t9", True, inset

    def detect_and_set_mode(
        self,
        want_chinese: bool,
        force_probe: bool = False,
        layout: str = "qwerty",
    ) -> None:
        target_layout = "qwerty" if not want_chinese else layout
        if (
            not force_probe
            and self.current_chinese == want_chinese
            and (not want_chinese or self.layout == target_layout)
        ):
            return
        if force_probe or self.current_chinese is None:
            detected_layout, detected_chinese, detected_inset = self._probe_layout_and_language()
            self._set_active_geometry(detected_layout, detected_inset)
            self.current_chinese = detected_chinese
            if detected_chinese == want_chinese and (
                not want_chinese or detected_layout == target_layout
            ):
                return
        if self.current_chinese != want_chinese or (
            want_chinese and self.layout != target_layout
        ):
            self.prep("text_multiline_default")
            for _ in range(6):
                self.tap_key("globe", settle_s=0.24)
                detected_layout, detected_chinese, detected_inset = self._probe_layout_and_language()
                self._set_active_geometry(detected_layout, detected_inset)
                self.current_chinese = detected_chinese
                if detected_chinese == want_chinese and (
                    not want_chinese or detected_layout == target_layout
                ):
                    return
            raise AssertionError(
                f"Failed to switch to want_chinese={want_chinese}, layout={target_layout}; "
                "ensure English, Chinese Full Pinyin, and Chinese 9-Key (T9) keyboards are enabled"
            )

    def run_case(self, cid: str, name: str, fn: Callable[[], str]) -> None:
        t0 = time.monotonic()
        try:
            detail = fn()
            dt = int((time.monotonic() - t0) * 1000)
            self.results.append({"id": cid, "name": name, "status": "PASS", "ms": dt, "detail": detail})
            print(f"[PASS] {cid:4s} {name} ({dt}ms) -> {detail}", flush=True)
        except AssertionError as exc:
            dt = int((time.monotonic() - t0) * 1000)
            self.results.append({"id": cid, "name": name, "status": "FAIL", "ms": dt, "detail": str(exc)})
            print(f"[FAIL] {cid:4s} {name} ({dt}ms) -> {exc}", flush=True)
        except Exception as exc:
            dt = int((time.monotonic() - t0) * 1000)
            self.results.append(
                {"id": cid, "name": name, "status": "ERROR", "ms": dt, "detail": f"{type(exc).__name__}: {exc}"}
            )
            print(f"[ERR ] {cid:4s} {name} ({dt}ms) -> {type(exc).__name__}: {exc}", flush=True)

    # ======================== Group A: Chinese QWERTY & In-Composing Cursor ========================

    def test_a1_zh_basic_space_return(self) -> str:
        self.detect_and_set_mode(True)
        self.prep("text_multiline_default")
        self.type_keys("nihao", settle_s=0.22)
        ed1 = self.client.get_state(include_events=False)["editor"]
        assert ed1["hasComposing"] and ed1["composingText"] == "nihao", f"got {ed1['composingText']!r}"
        self.tap_key("space", settle_s=0.16)
        ed2 = self.client.get_state(include_events=False)["editor"]
        assert not ed2["hasComposing"] and ed2["text"] == "你好", f"space got {ed2['text']!r}"
        ea_before = ed2["metrics"]["editorActionCount"]
        self.tap_seq(["a", "b", "c", "return"], settle_s=0.18)
        ed3 = self.client.get_state(include_events=False)["editor"]
        assert not ed3["hasComposing"] and ed3["text"] == "你好abc", f"return got {ed3['text']!r}"
        assert ed3["metrics"]["editorActionCount"] == ea_before, "Return confirm fired editorAction"
        return f"space={ed2['text']!r}, return_confirm={ed3['text']!r}"

    def test_a2_zh_in_composing_cursor_partial_select_undo(self) -> str:
        self.detect_and_set_mode(True)
        self.prep("text_multiline_default")
        self.type_keys("nimenhaoya", settle_s=0.26)
        assert self.client.get_state(include_events=False)["editor"]["composingText"] == "nimenhaoya"
        self.client.set_selection(2, 2)
        time.sleep(0.28)
        self.tap_key("cand0", settle_s=0.22)
        ed2 = self.client.get_state(include_events=False)["editor"]
        assert ed2["hasComposing"] and ed2["composingText"] == "你menhaoya", f"got {ed2['composingText']!r}"
        assert ed2["selectionStart"] == len("你menhaoya"), f"caret={ed2['selectionStart']}"
        self.tap_key("delete", settle_s=0.18)
        ed3 = self.client.get_state(include_events=False)["editor"]
        assert ed3["hasComposing"] and ed3["composingText"] == "nimenhaoya" and ed3["selectionStart"] == 10
        self.client.set_selection(0, 0)
        time.sleep(0.18)
        before_m = self.client.get_state(include_events=False)["editor"]["metrics"]
        self.tap_key("delete", settle_s=0.14)
        ed4 = self.client.get_state(include_events=False)["editor"]
        after_m = ed4["metrics"]
        assert ed4["composingText"] == "nimenhaoya" and ed4["selectionStart"] == 0
        assert after_m["deleteSurroundingCount"] == before_m["deleteSurroundingCount"]
        assert after_m["setComposingCount"] == before_m["setComposingCount"]
        assert after_m["keyEventCount"] == before_m["keyEventCount"]
        return "ni|menhaoya->你menhaoya->undo->nimenhaoya; caret=0 delete=0 IC calls"

    def test_a3_zh_trackpad_clamp_and_cancel_trigger(self) -> str:
        self.detect_and_set_mode(True)
        self.prep("text_multiline_default", text="前", selection_start=1, selection_end=1)
        self.type_keys("nihao", settle_s=0.20)
        self.trackpad_drag_space(-420, hold_s=0.50, steps=8)
        st2 = self.client.get_state(include_events=False)["editor"]
        assert st2["hasComposing"] and st2["composingText"] == "nihao" and st2["selectionStart"] == 1

        self.prep(
            "text_multiline_default",
            triggers=[{"onEvent": "set_composing", "afterCount": 2, "action": "cancel_composing"}],
        )
        self.tap_seq(["n", "i"], sleep_between=0.06, settle_s=0.18)
        mid = self.client.get_state(include_events=False)["editor"]
        assert mid["metrics"]["triggerFiredCount"] >= 1 and not mid["hasComposing"]
        self.type_keys("hao", settle_s=0.20)
        self.tap_key("space", settle_s=0.18)
        end = self.client.get_state(include_events=False)["editor"]
        assert not end["hasComposing"] and end["text"] == "ni好", f"got {end['text']!r}"
        return f"trackpad_clamp={st2['selectionStart']}; cancel_trigger={end['text']!r}"

    def test_a4_webview_empty_composing(self) -> str:
        self.detect_and_set_mode(True)
        self.prep("behavior_webview_empty_composing")
        self.tap_seq(["n", "i", "delete", "delete"], settle_s=0.15)
        st_empty = self.client.get_state(include_events=False)["editor"]
        assert st_empty["text"] == "" and not st_empty["hasComposing"]
        self.type_keys("hao", settle_s=0.20)
        self.tap_key("space", settle_s=0.18)
        assert self.client.get_state(include_events=False)["editor"]["text"] == "好"
        return "webview empty_composing recovery ok"

    def test_a5_zh_selection_escape_mixed_case_english_and_mid_edit(self) -> str:
        self.detect_and_set_mode(True)

        # 1) Moving selection outside composing or forming a non-empty range ends composing.
        self.prep("text_multiline_default", text="前", selection_start=1, selection_end=1)
        self.type_keys("nihao", settle_s=0.20)
        assert self.client.get_state(include_events=False)["editor"]["hasComposing"]
        self.client.set_selection(0, 0)
        time.sleep(0.18)
        ed_out = self.client.get_state(include_events=False)["editor"]
        assert not ed_out["hasComposing"] and ed_out["text"] == "前nihao", f"outside tap: {ed_out}"

        self.prep("text_multiline_default")
        self.type_keys("nihao", settle_s=0.20)
        self.client.set_selection(1, 3)
        time.sleep(0.18)
        ed_range = self.client.get_state(include_events=False)["editor"]
        assert not ed_range["hasComposing"] and ed_range["text"] == "nihao", f"range sel: {ed_range}"

        # 2) Uppercase Latin commits pending pinyin literally (e.g. iOS).
        self.prep("text_multiline_default")
        self.tap_seq(["i", "shift", "o", "shift", "s"], sleep_between=0.05, settle_s=0.16)
        ed_ios = self.client.get_state(include_events=False)["editor"]
        assert not ed_ios["hasComposing"] and ed_ios["text"] == "iOS", f"mixed case got {ed_ios['text']!r}"

        # 3) Mixed English: non-pinyin "wifi" -> "WiFi" in slot 0; legal short "ok" keeps Chinese first.
        self.prep("text_multiline_default")
        self.type_keys("wifi", settle_s=0.22)
        self.tap_key("space", settle_s=0.18)
        ed_wifi = self.client.get_state(include_events=False)["editor"]
        assert not ed_wifi["hasComposing"] and ed_wifi["text"] == "WiFi", f"wifi got {ed_wifi['text']!r}"

        self.prep("text_multiline_default")
        self.type_keys("ok", settle_s=0.22)
        self.tap_key("space", settle_s=0.18)
        ed_ok = self.client.get_state(include_events=False)["editor"]
        assert not ed_ok["hasComposing"] and ed_ok["text"].lower() != "ok" and len(ed_ok["text"]) > 0, (
            f"short abbrev 'ok' should keep Chinese in slot 0, got {ed_ok['text']!r}"
        )

        # 4) Mid-span insert + delete inside QWERTY composing re-queries whole string cleanly.
        self.prep("text_multiline_default")
        self.type_keys("nihao", settle_s=0.20)
        self.client.set_selection(2, 2)
        time.sleep(0.18)
        self.tap_key("m", settle_s=0.18)
        ed_ins = self.client.get_state(include_events=False)["editor"]
        assert ed_ins["composingText"] == "nimhao" and ed_ins["selectionStart"] == 3, f"ins={ed_ins}"
        self.tap_key("delete", settle_s=0.18)
        ed_del = self.client.get_state(include_events=False)["editor"]
        assert ed_del["composingText"] == "nihao" and ed_del["selectionStart"] == 2, f"del={ed_del}"
        self.tap_key("space", settle_s=0.18)
        ed_sp = self.client.get_state(include_events=False)["editor"]
        assert not ed_sp["hasComposing"] and ed_sp["text"] == "你好", f"sp={ed_sp}"
        return f"escape/range ok; iOS={ed_ios['text']!r}; wifi={ed_wifi['text']!r}; ok->{ed_ok['text']!r}; mid-edit->你好"

    # ======================== Group F: Chinese T9 (9-Key) Basic & Lightweight Cursor ========================

    def test_f1_t9_basic_space_return_confirm(self) -> str:
        self.detect_and_set_mode(True, layout="t9")
        self.prep("text_multiline_default")
        self.type_keys("64426", settle_s=0.24)
        ed1 = self.client.get_state(include_events=False)["editor"]
        assert ed1["hasComposing"] and ed1["composingText"] == "ni hao", f"got {ed1['composingText']!r}"
        assert ed1["selectionStart"] == len("ni hao"), f"caret={ed1['selectionStart']}"
        self.tap_key("space", settle_s=0.18)
        ed2 = self.client.get_state(include_events=False)["editor"]
        assert not ed2["hasComposing"] and ed2["text"] == "你好", f"space got {ed2['text']!r}"

        self.prep("text_multiline_default")
        self.type_keys("64", settle_s=0.22)
        assert self.client.get_state(include_events=False)["editor"]["composingText"] == "ni"
        ea_before = self.client.get_state(include_events=False)["editor"]["metrics"]["editorActionCount"]
        self.tap_key("return", settle_s=0.18)
        ed3 = self.client.get_state(include_events=False)["editor"]
        assert not ed3["hasComposing"] and ed3["text"] == "ni", f"return confirm got {ed3['text']!r}"
        assert ed3["metrics"]["editorActionCount"] == ea_before, "T9 Return confirm fired editorAction"
        return f"space={ed2['text']!r}, return_confirm={ed3['text']!r}"

    def test_f2_t9_mid_span_delete_insert_and_start_clamp(self) -> str:
        self.detect_and_set_mode(True, layout="t9")
        self.prep("text_multiline_default")
        self.type_keys("64426", settle_s=0.24)
        assert self.client.get_state(include_events=False)["editor"]["composingText"] == "ni hao"
        self.client.set_selection(2, 2)
        time.sleep(0.18)
        self.tap_key("delete", settle_s=0.22)
        ed_del = self.client.get_state(include_events=False)["editor"]
        assert ed_del["hasComposing"] and ed_del["composingText"] == "mian", f"got {ed_del['composingText']!r}"
        assert ed_del["selectionStart"] == 1, f"caret={ed_del['selectionStart']}"

        self.prep("text_multiline_default")
        self.type_keys("64426", settle_s=0.24)
        self.client.set_selection(2, 2)
        time.sleep(0.18)
        self.tap_key("4", settle_s=0.24)
        ed_ins = self.client.get_state(include_events=False)["editor"]
        assert ed_ins["hasComposing"] and ed_ins["composingText"] == "ni hai gan", (
            f"mid insert got {ed_ins['composingText']!r}"
        )
        assert ed_ins["selectionStart"] == 4, f"caret={ed_ins['selectionStart']}"

        self.prep("text_multiline_default")
        self.type_keys("64", settle_s=0.22)
        self.client.set_selection(0, 0)
        time.sleep(0.18)
        before_m = self.client.get_state(include_events=False)["editor"]["metrics"]
        self.tap_key("delete", settle_s=0.16)
        ed_start = self.client.get_state(include_events=False)["editor"]
        after_m = ed_start["metrics"]
        assert ed_start["composingText"] == "ni" and ed_start["selectionStart"] == 0
        assert after_m["deleteSurroundingCount"] == before_m["deleteSurroundingCount"]
        assert after_m["setComposingCount"] == before_m["setComposingCount"]
        assert after_m["keyEventCount"] == before_m["keyEventCount"]
        return "ni|hao delete->mian(caret=1); ni|hao insert 4->ni hai gan(caret=4); caret=0 delete=0 IC calls"

    def test_f3_t9_trackpad_caret_clamp_and_candidate_caret_reset(self) -> str:
        self.detect_and_set_mode(True, layout="t9")
        self.prep("text_multiline_default")
        self.type_keys("6442", settle_s=0.22)
        assert self.client.get_state(include_events=False)["editor"]["composingText"] == "ni ha"
        self.client.set_selection(1, 1)
        time.sleep(0.18)
        self.tap_key("cand1", settle_s=0.24)
        ed_part = self.client.get_state(include_events=False)["editor"]
        assert ed_part["hasComposing"] and ed_part["composingText"] == "ha", (
            f"partial select got {ed_part['composingText']!r}"
        )
        assert ed_part["text"] == "你ha" and ed_part["selectionStart"] == len("你ha"), (
            f"candidate select must reset caret to end: {ed_part}"
        )
        self.tap_key("space", settle_s=0.18)
        ed_final = self.client.get_state(include_events=False)["editor"]
        assert not ed_final["hasComposing"] and ed_final["text"] == "你哈", f"got {ed_final['text']!r}"

        self.prep("text_multiline_default")
        self.type_keys("64426", settle_s=0.24)
        self.trackpad_drag_space(-420, hold_s=0.50, steps=8)
        ed_track = self.client.get_state(include_events=False)["editor"]
        assert ed_track["hasComposing"] and ed_track["composingText"] == "ni hao", (
            f"T9 trackpad must not commit composing: {ed_track}"
        )
        assert ed_track["selectionStart"] == 0, f"trackpad clamp caret={ed_track['selectionStart']}"
        return "partial select -> 你|ha caret=3 -> 你哈; trackpad clamp ni hao caret=0 preserved"

    def test_f4_t9_abbrev_syllable_alignment_and_space_anchor(self) -> str:
        self.detect_and_set_mode(True, layout="t9")

        # 1) Abbrev-expanded "644426" -> "ni hai gan" (6 raw digits, 8 display letters):
        #    tapping inside "gan" must delete 'g' (raw[3]), NOT saturate to tail 'n' (raw[5]).
        self.prep("text_multiline_default")
        self.type_keys("644426", settle_s=0.26)
        ed0 = self.client.get_state(include_events=False)["editor"]
        assert ed0["hasComposing"] and ed0["composingText"] == "ni hai gan", f"got {ed0['composingText']!r}"
        self.client.set_selection(8, 8)  # "ni hai g|an"
        time.sleep(0.18)
        self.tap_key("delete", settle_s=0.24)
        ed_del_g = self.client.get_state(include_events=False)["editor"]
        assert ed_del_g["hasComposing"] and ed_del_g["composingText"] == "ni hao", (
            f"expected deleting 'g' -> 'ni hao', got {ed_del_g['composingText']!r}"
        )
        assert ed_del_g["selectionStart"] == 4, f"expected caret=4 ('ni h|ao'), got {ed_del_g['selectionStart']}"

        # 2) Tapping after "hai" (offset 6) deletes '4' (hai) and re-anchors caret BEFORE space (2),
        #    rather than jumping across the space to 3.
        self.prep("text_multiline_default")
        self.type_keys("644426", settle_s=0.26)
        self.client.set_selection(6, 6)  # "ni hai| gan"
        time.sleep(0.18)
        self.tap_key("delete", settle_s=0.24)
        ed_del_hai = self.client.get_state(include_events=False)["editor"]
        assert ed_del_hai["hasComposing"] and ed_del_hai["composingText"] == "ni hao", (
            f"expected deleting 'hai' -> 'ni hao', got {ed_del_hai['composingText']!r}"
        )
        assert ed_del_hai["selectionStart"] == 2, (
            f"expected caret=2 ('ni| hao', before space), got {ed_del_hai['selectionStart']}"
        )

        # 3) Tapping after 'a' in "gan" (offset 9) deletes 'a' (raw[4]='2'), not tail 'n' ('6').
        self.prep("text_multiline_default")
        self.type_keys("644426", settle_s=0.26)
        self.client.set_selection(9, 9)  # "ni hai ga|n"
        time.sleep(0.18)
        self.tap_key("delete", settle_s=0.24)
        ed_del_a = self.client.get_state(include_events=False)["editor"]
        assert ed_del_a["hasComposing"] and ed_del_a["composingText"] != "ni hai ga", (
            f"offset 9 must delete 'a', not tail 'n': {ed_del_a}"
        )
        assert ed_del_a["selectionStart"] < len(ed_del_a["composingText"]), (
            f"caret should remain mid-span after deleting 'a': {ed_del_a}"
        )

        # 4) Pure 2-digit abbrev ("25": [abc][jkl] has zero 2-letter Mandarin syllables, so it
        #    always expands into 2 spaced syllables such as "bu ke" / "bei jing"):
        #    tapping right before the space deletes '2', leaving '5' (j/k/l) intact.
        self.prep("text_multiline_default")
        self.type_keys("25", settle_s=0.24)
        ed_ab = self.client.get_state(include_events=False)["editor"]
        comp_ab = ed_ab["composingText"]
        assert ed_ab["hasComposing"] and " " in comp_ab and len(comp_ab) > 2, f"unexpected 25: {comp_ab!r}"
        space_idx = comp_ab.index(" ")
        self.client.set_selection(space_idx, space_idx)
        time.sleep(0.18)
        self.tap_key("delete", settle_s=0.24)
        ed_ab_del = self.client.get_state(include_events=False)["editor"]
        assert ed_ab_del["hasComposing"] and ed_ab_del["selectionStart"] == 0, f"after 25 mid delete: {ed_ab_del}"
        # Remaining single digit must be '5' (j/k/l), NOT '2' (a/b/c).
        first_ch = ed_ab_del["composingText"][0].lower()
        assert first_ch in ("j", "k", "l", "5"), f"deleted wrong digit for 25: remaining={ed_ab_del['composingText']!r}"
        return f"ni hai g|an->ni hao(4); ni hai| gan->ni hao(2); 25({comp_ab})->del1->{ed_ab_del['composingText']}"

    def test_f5_t9_delimiter_normalization_and_pinyin_lock_caret_rules(self) -> str:
        self.detect_and_set_mode(True, layout="t9")

        # 1) "6'" deleting '6' at offset 1 must clear composing cleanly (never trap lone "'").
        self.prep("text_multiline_default")
        self.tap_seq(["6", "delimiter"], sleep_between=0.10, settle_s=0.24)
        ed_delim = self.client.get_state(include_events=False)["editor"]
        assert ed_delim["hasComposing"] and ed_delim["composingText"].endswith("'"), f"6' got {ed_delim}"
        self.client.set_selection(1, 1)
        time.sleep(0.18)
        self.tap_key("delete", settle_s=0.22)
        ed_cleared = self.client.get_state(include_events=False)["editor"]
        assert not ed_cleared["hasComposing"] and ed_cleared["text"] == "", (
            f"deleting before lone delimiter must clear composing, got {ed_cleared}"
        )

        # 2) "6'426" deleting '6' before delimiter strips leading "'" cleanly -> "hao" at caret 0.
        self.prep("text_multiline_default")
        self.tap_seq(["6", "delimiter", "4", "2", "6"], sleep_between=0.06, settle_s=0.26)
        ed_sep = self.client.get_state(include_events=False)["editor"]
        assert ed_sep["hasComposing"] and " " in ed_sep["composingText"], f"6'426 got {ed_sep}"
        first_space = ed_sep["composingText"].index(" ")
        self.client.set_selection(first_space, first_space)
        time.sleep(0.18)
        self.tap_key("delete", settle_s=0.24)
        ed_sep_del = self.client.get_state(include_events=False)["editor"]
        assert ed_sep_del["hasComposing"] and not ed_sep_del["composingText"].startswith("'"), (
            f"leading delimiter leaked: {ed_sep_del}"
        )
        assert ed_sep_del["composingText"] == "hao" and ed_sep_del["selectionStart"] == 0, f"got {ed_sep_del}"

        # 3) From caret=0, tapping「选拼音」resets caret to tail and immediate Delete unwinds it.
        self.prep("text_multiline_default")
        self.type_keys("64426", settle_s=0.24)
        assert self.client.get_state(include_events=False)["editor"]["composingText"] == "ni hao"
        self.client.set_selection(0, 0)
        time.sleep(0.18)
        self.tap_key("select_pinyin", settle_s=0.24)
        ed_cyc = self.client.get_state(include_events=False)["editor"]
        assert ed_cyc["hasComposing"] and "'" in ed_cyc["composingText"], f"cycle got {ed_cyc}"
        assert ed_cyc["selectionStart"] == len(ed_cyc["composingText"]), (
            f"cyclePinyin must reset caret to tail: {ed_cyc}"
        )
        self.tap_key("delete", settle_s=0.24)
        ed_unw = self.client.get_state(include_events=False)["editor"]
        assert ed_unw["hasComposing"] and ed_unw["composingText"] == "ni hao", (
            f"Delete after cyclePinyin must unwind without deleting digits: {ed_unw}"
        )

        # 4) From mid-span, tapping pinyin bar option 0 resets caret to tail; after editing suffix,
        #    moving to tail and deleting removes the trailing digit without prematurely unlocking "mi".
        self.prep("text_multiline_default")
        self.type_keys("64426", settle_s=0.24)
        self.client.set_selection(2, 2)
        time.sleep(0.18)
        self.tap_key("pinyin0", settle_s=0.24)
        ed_lock = self.client.get_state(include_events=False)["editor"]
        assert ed_lock["hasComposing"] and ed_lock["composingText"].startswith("mi'"), f"pinyin0 got {ed_lock}"
        assert ed_lock["selectionStart"] == len(ed_lock["composingText"]), f"pinyin0 caret: {ed_lock}"

        # Delete '2' inside suffix ("mi' ga|o" -> offset len-1), then move to tail and press Delete.
        self.client.set_selection(len(ed_lock["composingText"]) - 1, len(ed_lock["composingText"]) - 1)
        time.sleep(0.18)
        self.tap_key("delete", settle_s=0.24)
        ed_suf_del = self.client.get_state(include_events=False)["editor"]
        assert ed_suf_del["hasComposing"] and ed_suf_del["composingText"].startswith("mi'"), (
            f"suffix delete should keep mi' lock: {ed_suf_del}"
        )
        self.client.set_selection(len(ed_suf_del["composingText"]), len(ed_suf_del["composingText"]))
        time.sleep(0.18)
        self.tap_key("delete", settle_s=0.24)
        ed_tail_del = self.client.get_state(include_events=False)["editor"]
        assert ed_tail_del["hasComposing"] and ed_tail_del["composingText"].startswith("mi'"), (
            f"tail delete after suffix edit must trim suffix, not prematurely unlock mi': {ed_tail_del}"
        )
        return "6'->cleared; 6'426->hao(0); caret=0 cycle->tail->unwind; mi' suffix edit preserves lock on tail delete"

    def test_f6_t9_hostile_fifo_rotation_punct_and_numeric_fallback(self) -> str:
        self.detect_and_set_mode(True, layout="t9")

        # 1) Hostile editor rejecting setSelection: T9 trackpad drag reconciles to tail,
        #    and mid-span insert reconciles to tail before next Delete.
        self.prep(
            "text_multiline_default",
            ic_policy={"rejectMethods": ["setSelection"], "nullContextMethods": ["getSurroundingText"]},
        )
        self.type_keys("64426", settle_s=0.24)
        self.trackpad_drag_space(-300, hold_s=0.50, steps=6)
        ed_rej = self.client.get_state(include_events=False)["editor"]
        assert ed_rej["hasComposing"] and ed_rej["composingText"] == "ni hao" and ed_rej["selectionStart"] == 6, (
            f"t9 hostile trackpad: {ed_rej}"
        )
        self.tap_key("delete", settle_s=0.24)
        ed_rej_del = self.client.get_state(include_events=False)["editor"]
        assert ed_rej_del["hasComposing"] and ed_rej_del["composingText"] == "ni ha", (
            f"t9 FIFO reconcile should delete tail '6' -> 'ni ha', got {ed_rej_del['composingText']!r}"
        )

        # Mid-span insert under rejected setSelection reconciles to tail before next Delete.
        self.prep("text_multiline_default", ic_policy={"rejectMethods": ["setSelection"]})
        self.type_keys("64426", settle_s=0.24)
        self.client.set_selection(2, 2)
        time.sleep(0.18)
        self.tap_key("4", settle_s=0.26)
        ed_mid_rej = self.client.get_state(include_events=False)["editor"]
        assert ed_mid_rej["composingText"] == "ni hai gan" and ed_mid_rej["selectionStart"] == len("ni hai gan"), (
            f"t9 mid-span rejected setSelection state: {ed_mid_rej}"
        )
        self.tap_key("delete", settle_s=0.24)
        ed_mid_rej_del = self.client.get_state(include_events=False)["editor"]
        assert ed_mid_rej_del["hasComposing"] and ed_mid_rej_del["composingText"] != "ni hao", (
            f"reconciled tail delete should delete '6', not inserted '4': {ed_mid_rej_del}"
        )

        # 2) T9 rotation preserves mid-span caret & locked pinyin across P -> L -> P.
        try:
            self.client.set_orientation("portrait")
            time.sleep(0.35)
            self.prep("text_single_line")
            self.type_keys("64426", settle_s=0.24)
            self.client.set_selection(2, 2)
            time.sleep(0.18)
            self.client.set_orientation("landscape")
            time.sleep(0.85)
            ed_land = self.client.get_state(include_events=False)["editor"]
            assert ed_land["hasComposing"] and ed_land["composingText"] == "ni hao" and ed_land["selectionStart"] == 2, (
                f"T9 landscape lost composing/caret: {ed_land}"
            )
            self.client.set_orientation("portrait")
            time.sleep(0.85)
            ed_port = self.client.get_state(include_events=False)["editor"]
            assert ed_port["hasComposing"] and ed_port["composingText"] == "ni hao" and ed_port["selectionStart"] == 2, (
                f"T9 portrait return lost composing/caret: {ed_port}"
            )
            self.tap_key("space", settle_s=0.20)
            assert self.client.get_state(include_events=False)["editor"]["text"] == "你好"
        finally:
            try:
                self.client.set_orientation("unspecified")
                time.sleep(0.35)
            except Exception:
                pass

        # 3) T9 punctuation tap-cycling (",。?!") cycles ， -> 。 and confirms after timeout.
        self.prep("text_multiline_default")
        self.tap_seq(["punct", "punct"], sleep_between=0.12, settle_s=1.05)
        ed_punct = self.client.get_state(include_events=False)["editor"]
        assert not ed_punct["hasComposing"] and ed_punct["text"] == "。", f"t9 punct cycle got {ed_punct}"

        # 4) Numeric HARD field from T9 falls back to English numeric plane and auto-restores T9 on leave.
        self.prep("number_plain")
        qx, qy = self.qwerty_geom.key_xy("q")
        self.client.tap(qx, qy)
        time.sleep(0.14)
        ed_num = self.client.get_state(include_events=False)["editor"]
        assert not ed_num["hasComposing"] and ed_num["text"] == "1", f"t9 numeric fallback got {ed_num}"
        self.prep("text_multiline_default")
        self.type_keys("64", settle_s=0.22)
        ed_back = self.client.get_state(include_events=False)["editor"]
        assert ed_back["hasComposing"] and ed_back["composingText"] == "ni", (
            f"leaving numeric field must restore T9, got {ed_back}"
        )
        self.tap_key("delete", settle_s=0.06)
        self.tap_key("delete", settle_s=0.06)
        return "hostile FIFO->ni ha; T9 P->L->P ni|hao(2)->你好; punct->。; numeric->1->T9 restored"

    # ======================== Group B: Field Policy (HARD / SOFT / NONE) ========================

    def test_b1_hard_lock_and_number_plane(self) -> str:
        self.detect_and_set_mode(True)
        self.prep("text_password")
        self.maybe_screencap("case_b1_password.png")
        self.tap_seq(["a", "globe", "b"], sleep_between=0.08, settle_s=0.12)
        ed_pw = self.client.get_state(include_events=False)["editor"]
        assert not ed_pw["hasComposing"] and ed_pw["text"] == "ab", f"pw={ed_pw['text']!r}"

        self.prep("edge_classless_hidden_password")
        self.tap_seq(["a", "globe", "b"], sleep_between=0.08, settle_s=0.12)
        ed_hpw = self.client.get_state(include_events=False)["editor"]
        assert not ed_hpw["hasComposing"] and ed_hpw["text"] == "ab"

        for fid in ("number_plain", "number_password", "number_dirty_multiline", "phone_number", "datetime_normal"):
            self.prep(fid)
            if fid == "number_plain":
                self.maybe_screencap("case_b1_number.png")
            self.tap_key("q", settle_s=0.12)
            ed_n = self.client.get_state(include_events=False)["editor"]
            assert not ed_n["hasComposing"] and ed_n["text"] == "1", f"{fid}: got {ed_n['text']!r}"

        self.prep("text_multiline_default")
        self.tap_key("n", settle_s=0.14)
        ed_r = self.client.get_state(include_events=False)["editor"]
        assert ed_r["hasComposing"] and ed_r["composingText"] == "n"
        self.tap_key("delete", settle_s=0.06)
        return "2 password HARD locks + 5 numeric planes ok; zh auto-restored"

    def test_b2_soft_fallback_and_caps_conflicts(self) -> str:
        self.detect_and_set_mode(True)
        for fid in ("text_email", "text_visible_password", "edge_classless_visible_password", "flag_force_ascii"):
            self.prep(fid)
            self.tap_key("a", settle_s=0.12)
            ed1 = self.client.get_state(include_events=False)["editor"]
            assert not ed1["hasComposing"] and ed1["text"] == "a", f"{fid}: {ed1['text']!r}"
            self.tap_seq(["globe", "n"], sleep_between=0.14, settle_s=0.14)
            ed2 = self.client.get_state(include_events=False)["editor"]
            assert ed2["hasComposing"] and ed2["composingText"] == "n", f"{fid} globe->zh failed"

        self.detect_and_set_mode(False, force_probe=True)
        normal_en_inset = int(self.prep("text_single_line")["geometry"]["imeBottomInsetPx"])
        for fid in ("caps_email_conflict", "caps_uri_conflict", "caps_password_conflict"):
            st = self.prep(fid)
            inset = int(st["geometry"]["imeBottomInsetPx"])
            if "password" in fid:
                assert inset < normal_en_inset, f"{fid} should hide suggestion bar (inset={inset}, normal={normal_en_inset})"
            else:
                assert inset == normal_en_inset, f"{fid} should keep static QuickType bar (inset={inset}, normal={normal_en_inset})"
            self.tap_key("a", settle_s=0.12)
            assert self.client.get_state(include_events=False)["editor"]["text"] == "a", f"{fid} leaked caps"
        return "4 SOFT fields + 3 caps_conflict suppressed + email/uri QuickType bar verified"

    def test_b3_none_keep_chinese_edge_classes(self) -> str:
        self.detect_and_set_mode(True)
        for fid in ("edge_classless_multiline_send", "edge_unknown_class", "text_uri", "text_phonetic"):
            self.prep(fid)
            self.tap_key("n", settle_s=0.12)
            ed = self.client.get_state(include_events=False)["editor"]
            assert ed["hasComposing"] and ed["composingText"] == "n", f"{fid}: {ed}"
            self.tap_key("delete", settle_s=0.06)
        return "4 edge NONE classes preserved Chinese"

    # ======================== Group C: Return Key Action Matrix (21 cases) ========================

    def _run_return_probe(self, field_id: str, cap: Optional[str] = None) -> Dict[str, Any]:
        st0 = self.prep(field_id, text="x", selection_start=1, selection_end=1)
        if cap:
            self.maybe_screencap(cap)
        seq0 = st0["editor"]["latestSeq"]
        self.tap_key("return", settle_s=0.14)
        return self.client.get_state(since_seq=seq0, max_events=32)["editor"]

    def test_c1_return_standard_actions(self) -> str:
        self.detect_and_set_mode(False)
        expected = [
            ("action_search", 3),
            ("action_send", 4),
            ("action_send_multiline", 4),
            ("action_multiline_done", 6),
            ("action_go", 2),
            ("action_next", 5),
            ("action_previous", 7),
            ("text_ime_multiline", 3),
            ("edge_classless_multiline_send", 4),
        ]
        for fid, want_id in expected:
            ed = self._run_return_probe(fid)
            ea = [e for e in ed["events"] if e["type"] == "editor_action"]
            got = ea[-1].get("intArg") if ea else None
            assert got == want_id, f"{fid}: want={want_id}, got={got}, ev={ed['events']}"
        return f"{len(expected)}/{len(expected)} standard actions ok"

    def test_c2_return_veto_navigate_custom_reserved(self) -> str:
        self.detect_and_set_mode(False)

        def check_action(fid: str, want_id: Optional[int], want_newline: bool = False, cap: Optional[str] = None) -> None:
            ed = self._run_return_probe(fid, cap=cap)
            ea = [e for e in ed["events"] if e["type"] == "editor_action"]
            got = ea[-1].get("intArg") if ea else None
            if want_id is not None:
                assert got == want_id, f"{fid}: want={want_id}, got={got}"
            else:
                assert got is None, f"{fid}: unexpected action={got}"
                if want_newline:
                    assert ed["text"] == "x\n", f"{fid}: got {ed['text']!r}"
                else:
                    assert any(e["type"] == "key_event" for e in ed["events"]), f"{fid}: missing key_event"

        check_action("action_no_enter_action", None, want_newline=True)
        check_action("action_single_no_enter_action", None, want_newline=False)
        check_action("action_none", None, want_newline=False)
        check_action("action_none_with_navigate", None, want_newline=False)
        check_action("action_navigate_next", 5)
        check_action("action_multiline_navigate_next", None, want_newline=True)
        check_action("action_custom_label", 6)
        check_action("action_custom_label_xml_style", 2, cap="case_c2_custom_xml.png")
        check_action("action_custom_label_long", 101, cap="case_c2_custom_long.png")
        check_action("action_custom_label_zero_no_mask", None, want_newline=False)
        check_action("action_custom_label_none_with_done", 6)
        check_action("action_reserved_code", None, want_newline=False)
        return "12/12 veto/navigate/custom-label/reserved cases matched ReturnKey contract"

    # ======================== Group D: AutoCaps, Emoji, Quirks & FIFO Caret Sync ========================

    def test_d1_english_autocaps(self) -> str:
        self.detect_and_set_mode(False)
        self.prep("text_cap_characters")
        self.type_keys("ab", settle_s=0.12)
        assert self.client.get_state(include_events=False)["editor"]["text"] == "AB"

        self.prep("text_cap_words")
        self.type_keys("hi t", settle_s=0.14)
        assert self.client.get_state(include_events=False)["editor"]["text"] == "Hi T"

        self.prep("text_cap_sentences", text="Hi. ", selection_start=4, selection_end=4)
        self.type_keys("ok", settle_s=0.12)
        assert self.client.get_state(include_events=False)["editor"]["text"] == "Hi. Ok"

        self.prep("behavior_autocaps_sentences", use_sample=True)
        self.tap_key("a", settle_s=0.12)
        tail = self.client.get_state(include_events=False)["editor"]["text"][-12:]
        assert tail.endswith("A"), f"expected capitalized after quote sentence end, got {tail!r}"
        return f"CHARS/WORDS/SENT + sample_tail={tail!r}"

    def test_d2_emoji_grapheme_delete(self) -> str:
        self.detect_and_set_mode(False)
        st = self.prep("behavior_emoji_grapheme", use_sample=True)
        expected_clusters = ["z", "👍🏽", "🇨🇳", "👨‍👩‍👧‍👦", "a"]
        cur = st["editor"]["text"]
        assert cur == "a👨‍👩‍👧‍👦🇨🇳👍🏽z", f"unexpected sample: {cur!r}"
        removed_seq = []
        for want_removed in expected_clusters:
            self.tap_key("delete", settle_s=0.09)
            nxt = self.client.get_state(include_events=False)["editor"]["text"]
            removed = cur[len(nxt):]
            assert removed == want_removed, f"expected cluster {want_removed!r}, deleted {removed!r} (rem={nxt!r})"
            removed_seq.append(removed)
            cur = nxt
        assert cur == ""
        return f"deleted 5/5 intact clusters: {removed_seq}"

    def test_d3a_host_quirks_baseline(self) -> str:
        self.detect_and_set_mode(False)
        self.prep("behavior_raw_terminal_strict")
        self.tap_key("a", settle_s=0.10)
        seq0 = self.client.get_state(include_events=False)["editor"]["latestSeq"]
        self.tap_key("delete", settle_s=0.12)
        ed_raw = self.client.get_state(since_seq=seq0, max_events=16)["editor"]
        assert ed_raw["text"] == "" and any(e["type"] == "key_event" for e in ed_raw["events"])

        self.prep("behavior_termux_empty_echo")
        self.tap_seq(["l", "s", "delete"], settle_s=0.12)
        assert self.client.get_state(include_events=False)["editor"]["text"] == "l"

        self.prep("behavior_chat_clear_restart")
        self.tap_seq(["h", "i", "return"], sleep_between=0.05, settle_s=0.22)
        assert self.client.get_state(include_events=False)["editor"]["text"] == ""
        self.type_keys("ok", settle_s=0.12)
        assert self.client.get_state(include_events=False)["editor"]["text"] == "Ok"

        self.prep("behavior_uppercase_filter")
        self.tap_seq(["a", "space", "b", "delete"], settle_s=0.12)
        assert self.client.get_state(include_events=False)["editor"]["text"] == "A"

        self.prep("edge_max_length_10")
        self.type_keys("abcdefghijkl", settle_s=0.12)
        assert len(self.client.get_state(include_events=False)["editor"]["text"]) == 10
        return "5/5 quirks (raw_strict/termux/chat_clear/uppercase_filter/max_len_10) ok"

    def test_d3b_rejected_set_selection_resyncs_caret_and_undo(self) -> str:
        self.detect_and_set_mode(True)
        self.prep(
            "text_multiline_default",
            ic_policy={"rejectMethods": ["setSelection"], "nullContextMethods": ["getSurroundingText"]},
        )
        self.type_keys("nihao", settle_s=0.20)
        # Drag left across all 5 chars; host rejects setSelection -> real caret stays at 5.
        self.trackpad_drag_space(-300, hold_s=0.50, steps=6)
        s_drag = self.client.get_state(include_events=False)["editor"]
        assert s_drag["hasComposing"] and s_drag["composingText"] == "nihao" and s_drag["selectionStart"] == 5
        # FIFO sync barrier reconciled caret back to 5 -> Delete MUST delete 'o', NOT block at 0!
        self.tap_key("delete", settle_s=0.18)
        s_del = self.client.get_state(include_events=False)["editor"]
        assert s_del["composingText"] == "niha" and s_del["selectionStart"] == 4, f"after delete: {s_del}"
        # Re-type 'o' and Space -> clean "你好"
        self.tap_key("o", settle_s=0.20)
        self.tap_key("space", settle_s=0.18)
        s_sp = self.client.get_state(include_events=False)["editor"]
        assert not s_sp["hasComposing"] and s_sp["text"] == "你好", f"after space: {s_sp}"
        return "reject setSelection reconciled to caret=5 -> Delete='niha' -> Space='你好'"

    def test_d3c_clamped_set_selection_syncs_prefix_mode(self) -> str:
        self.detect_and_set_mode(True)
        self.prep("text_multiline_default", ic_policy={"clampSelectionMax": 2})
        self.type_keys("nihao", settle_s=0.20)
        # Drag left ~1 step (IME expects 4), host clamps setSelection(4,4) -> 2 (`ni|hao`).
        self.trackpad_drag_space(-70, hold_s=0.50, steps=3)
        s_drag = self.client.get_state(include_events=False)["editor"]
        assert s_drag["hasComposing"] and s_drag["selectionStart"] == 2, f"clamped sel={s_drag['selectionStart']}"
        time.sleep(0.24)
        # Prefix query mode synced to `ni` -> Space selects "你" leaving "hao" in composing!
        self.tap_key("space", settle_s=0.22)
        s_sp = self.client.get_state(include_events=False)["editor"]
        assert s_sp["hasComposing"] and s_sp["composingText"] == "你hao", f"expected '你hao', got {s_sp['composingText']!r}"
        return "clampSelectionMax=2 reconciled to ni|hao -> Space='你hao'"

    def test_d3d_unverified_null_context_falls_back_cleanly(self) -> str:
        self.detect_and_set_mode(True)
        self.prep(
            "text_multiline_default",
            ic_policy={
                "rejectMethods": ["setSelection"],
                "nullContextMethods": ["getSurroundingText", "getTextBeforeCursor", "getTextAfterCursor"],
            },
        )
        self.type_keys("nihao", settle_s=0.18)
        self.trackpad_drag_space(-260, hold_s=0.50, steps=6)
        s_end = self.client.get_state(include_events=False)["editor"]
        assert not s_end["hasComposing"] and s_end["text"] == "nihao", f"expected graceful commitTypedLetters: {s_end}"
        return "reject setSelection + all null context -> graceful commitTypedLetters('nihao')"

    def test_d3e_mid_span_edit_reconciles_rejected_set_selection(self) -> str:
        self.detect_and_set_mode(True)
        self.prep("text_multiline_default", ic_policy={"rejectMethods": ["setSelection"]})
        self.type_keys("nihao", settle_s=0.20)
        # Host tap inside composing (`ni|hao`) succeeds without IC.setSelection.
        self.client.set_selection(2, 2)
        time.sleep(0.20)
        # Typing 'm' calls setComposingTextWithCaret("nimhao", 3); host rejects IC.setSelection(3,3) -> real caret=6.
        self.tap_key("m", settle_s=0.18)
        s_mid = self.client.get_state(include_events=False)["editor"]
        assert s_mid["composingText"] == "nimhao" and s_mid["selectionStart"] == 6
        # Next Delete reconciles caret=6 before editing -> deletes 'o' -> "nimha" (NOT "nihao")!
        self.tap_key("delete", settle_s=0.18)
        s_del = self.client.get_state(include_events=False)["editor"]
        assert s_del["composingText"] == "nimha" and s_del["selectionStart"] == 5, f"got {s_del['composingText']!r} sel={s_del['selectionStart']}"
        return "mid-span rejected setSelection reconciled to end -> Delete='nimha'"

    # ======================== Group E: Dual-Slot, Clipboard, Rotation, Full 84-Field Batch Sweep ========================

    def test_e1_dual_slot_focus_switch(self) -> str:
        self.detect_and_set_mode(True)
        self.client.prepare_dual_slot(
            primary={"fieldId": "text_password", "text": ""},
            secondary={"fieldId": "text_multiline_default", "text": ""},
            focus_slot="secondary",
            show_ime=True,
            wait_for_ic=True,
            timeout_ms=4000,
        )
        # primary is text_password (870px) and secondary is text_multiline_default (1000px);
        # match prep()'s 0.24s bar-resize settle so WindowManager commits the 1000px frame.
        time.sleep(0.24)
        self.tap_key("n", settle_s=0.14)
        sec0 = self.client.get_state(slot="secondary", include_events=False)["editor"]
        assert sec0["composingText"] == "n", f"got composing={sec0['composingText']!r} text={sec0['text']!r}"

        self.client.focus(slot="primary", show_ime=True)
        time.sleep(0.22)
        self.tap_key("a", settle_s=0.14)
        p1 = self.client.get_state(slot="primary", include_events=False)["editor"]
        assert not p1["hasComposing"] and p1["text"] == "a"

        self.client.focus(slot="secondary", show_ime=True)
        time.sleep(0.22)
        self.tap_key("i", settle_s=0.14)
        assert self.client.get_state(slot="secondary", include_events=False)["editor"]["hasComposing"]
        self.client.reset()
        return "dual-slot secondary(zh)->primary(pw=en)->secondary(zh) ok"

    def test_e2_clipboard_capsule_privacy(self) -> str:
        self.detect_and_set_mode(True)
        self.client.set_clipboard(clear=True)
        time.sleep(0.14)
        base_inset = int(self.prep("text_multiline_default")["geometry"]["imeBottomInsetPx"])

        self.client.set_clipboard(text="DeepKeyClip2027", sensitive=False)
        time.sleep(0.50)
        norm_inset = int(self.client.get_state(include_events=False)["geometry"]["imeBottomInsetPx"])
        self.maybe_screencap("case_e2_capsule_normal.png")
        assert norm_inset > base_inset, f"base={base_inset}, norm={norm_inset}"

        self.prep("text_password")
        time.sleep(0.22)
        pw_inset = int(self.client.get_state(include_events=False)["geometry"]["imeBottomInsetPx"])
        self.maybe_screencap("case_e2_capsule_password.png")
        assert pw_inset < base_inset, f"pw={pw_inset}, base={base_inset}"

        self.prep("text_multiline_default")
        self.client.set_clipboard(text="TopSecretOTP9999", sensitive=True)
        time.sleep(0.42)
        sens_inset = int(self.client.get_state(include_events=False)["geometry"]["imeBottomInsetPx"])
        assert sens_inset == base_inset, f"sens={sens_inset}, base={base_inset}"

        # Interactive paste: tapping the floating capsule while Chinese composing commits
        # the default candidate first, appends the clipped text, and collapses the capsule.
        self.client.set_clipboard(text="DeepKeyPaste2027", sensitive=False)
        time.sleep(0.50)
        st_cap = self.client.get_state(include_events=False)
        cap_inset = int(st_cap["geometry"]["imeBottomInsetPx"])
        assert cap_inset > base_inset, f"paste capsule did not appear: cap={cap_inset}, base={base_inset}"
        self.type_keys("nihao", settle_s=0.22)
        screen_w = int(st_cap["geometry"]["screenWidthPx"])
        screen_h = int(st_cap["geometry"]["screenHeightPx"])
        paste_x = int(round(screen_w * 0.45))
        paste_y = int(round(screen_h - base_inset - (cap_inset - base_inset) * 0.45))
        self.client.tap(paste_x, paste_y)
        time.sleep(0.32)
        st_after = self.client.get_state(include_events=False)
        ed_paste = st_after["editor"]
        after_inset = int(st_after["geometry"]["imeBottomInsetPx"])
        assert not ed_paste["hasComposing"] and ed_paste["text"] == "你好DeepKeyPaste2027", (
            f"capsule paste got {ed_paste}"
        )
        assert after_inset == base_inset, f"capsule did not collapse after paste: {after_inset} vs {base_inset}"
        self.client.set_clipboard(clear=True)
        return (
            f"base={base_inset}px, normal={norm_inset}px (+{norm_inset - base_inset}px), "
            f"pw={pw_inset}px, sens={sens_inset}px, paste={ed_paste['text']!r}"
        )

    def test_e3_rotation_recreate(self) -> str:
        self.detect_and_set_mode(True)
        try:
            # 1) Non-recreating Activity (CanvasActivity / demo) real orientation rotation:
            #    portrait -> landscape -> portrait preserves both plain composing and mid-span caret.
            self.client.set_orientation("portrait")
            time.sleep(0.35)
            self.prep("text_single_line")
            self.type_keys("nihao", settle_s=0.20)
            self.client.set_selection(2, 2)
            time.sleep(0.18)
            pre_demo = self.client.get_state(include_events=False)["editor"]
            assert pre_demo["hasComposing"] and pre_demo["composingText"] == "nihao" and pre_demo["selectionStart"] == 2, (
                f"pre_demo={pre_demo}"
            )

            self.client.set_orientation("landscape")
            time.sleep(0.85)
            land_demo = self.client.get_state(include_events=False)["editor"]
            assert land_demo["hasComposing"] and land_demo["composingText"] == "nihao" and land_demo["selectionStart"] == 2, (
                f"demo landscape lost composing/caret: text={land_demo['text']!r} "
                f"sel=[{land_demo['selectionStart']},{land_demo['selectionEnd']}] "
                f"comp=[{land_demo['composingStart']},{land_demo['composingEnd']}]"
            )

            self.client.set_orientation("portrait")
            time.sleep(0.85)
            port_demo = self.client.get_state(include_events=False)["editor"]
            assert port_demo["hasComposing"] and port_demo["composingText"] == "nihao" and port_demo["selectionStart"] == 2, (
                f"demo portrait return lost composing/caret: text={port_demo['text']!r} "
                f"sel=[{port_demo['selectionStart']},{port_demo['selectionEnd']}] "
                f"comp=[{port_demo['composingStart']},{port_demo['composingEnd']}]"
            )
            # Prefix-query Space selects "你" leaving "你hao" composing, second Space commits "你好".
            self.tap_key("space", settle_s=0.20)
            partial_demo = self.client.get_state(include_events=False)["editor"]
            assert partial_demo["hasComposing"] and partial_demo["composingText"] == "你hao", (
                f"demo post-rotation prefix space mismatch: {partial_demo}"
            )
            self.tap_key("space", settle_s=0.20)
            demo_committed = self.client.get_state(include_events=False)["editor"]
            assert demo_committed["text"] == "你好" and not demo_committed["hasComposing"], (
                f"demo post-rotation final space mismatch: {demo_committed['text']!r}"
            )

            # 2) Real Activity recreation on orientation change (RotationRecreateActivity):
            #    portrait -> landscape -> portrait with partial selection ("你hao") preserved.
            self.client.launch_stage("rotation_recreate", field_id="text_single_line")
            self.client.set_orientation("portrait")
            time.sleep(0.50)
            self.client.prepare_case(
                stage="rotation_recreate",
                field_id="text_single_line",
                clear=True,
                reset_events=True,
                focus=True,
                show_ime=True,
                wait_for_ic=True,
                timeout_ms=4000,
            )
            self.client.wait_for(ime_visible=True, timeout_ms=3500)
            time.sleep(0.20)
            self.type_keys("nihao", settle_s=0.20)
            self.client.set_selection(2, 2)
            time.sleep(0.18)
            self.tap_key("space", settle_s=0.20)
            pre_rot = self.client.get_state(include_events=False)
            assert pre_rot["editor"]["hasComposing"] and pre_rot["editor"]["composingText"] == "你hao", (
                f"pre_rot={pre_rot['editor']}"
            )
            recreate_before = int(pre_rot["host"]["recreateCount"])

            self.client.set_orientation("landscape")
            time.sleep(1.0)
            land_rot = self.client.get_state(include_events=False)
            assert int(land_rot["host"]["recreateCount"]) > recreate_before, (
                f"expected Activity recreation on rotation: before={recreate_before}, after={land_rot['host']['recreateCount']}"
            )
            assert land_rot["editor"]["hasComposing"] and land_rot["editor"]["composingText"] == "你hao", (
                f"rotation_recreate landscape lost composing: text={land_rot['editor']['text']!r} "
                f"comp=[{land_rot['editor']['composingStart']},{land_rot['editor']['composingEnd']}]"
            )

            self.client.set_orientation("portrait")
            time.sleep(1.0)
            port_rot = self.client.get_state(include_events=False)
            assert port_rot["editor"]["hasComposing"] and port_rot["editor"]["composingText"] == "你hao", (
                f"rotation_recreate portrait return lost composing: text={port_rot['editor']['text']!r} "
                f"comp=[{port_rot['editor']['composingStart']},{port_rot['editor']['composingEnd']}]"
            )
            # Immediate Delete after rotation must undo the partial selection back to "nihao"
            # (rather than deleting the trailing 'o'), then Space commits "你好".
            self.tap_key("delete", settle_s=0.20)
            undone = self.client.get_state(include_events=False)["editor"]
            assert undone["hasComposing"] and undone["composingText"] == "nihao", (
                f"rotation_recreate post-rotation delete failed to undo partial selection: "
                f"text={undone['text']!r} comp=[{undone['composingStart']},{undone['composingEnd']}]"
            )
            self.tap_key("space", settle_s=0.20)
            after = self.client.get_state(include_events=False)["editor"]
            assert after["text"] == "你好" and not after["hasComposing"], (
                f"rotation_recreate post-rotation space commit mismatch: text={after['text']!r}"
            )
            return (
                f"demo=ni|hao P->L->P->{demo_committed['text']}, "
                f"recreateCount={port_rot['host']['recreateCount']} (你hao P->L->P->undo=nihao->{after['text']})"
            )
        finally:
            try:
                self.client.close_rotation(wait_for_ready=True, timeout_ms=4000)
            except Exception:
                pass
            try:
                self.client.set_orientation("unspecified")
                time.sleep(0.30)
            except Exception:
                pass

    def test_e4_batch_sweep_all_84_catalog_fields(self) -> str:
        self.detect_and_set_mode(True)
        all_fields = self.client.list_fields()["fields"]
        steps = [
            {
                "method": "prepare_case",
                "payload": {
                    "stage": "demo",
                    "fieldId": f["id"],
                    "clear": True,
                    "resetEvents": True,
                    "focus": True,
                    "showIme": True,
                    "waitForInputConnection": True,
                    "timeoutMs": 3000,
                },
            }
            for f in all_fields
        ]
        res = self.client.batch(steps, stop_on_error=False, compact=True, timeout_s=60.0)
        assert res.get("ok"), f"batch sweep failed at index {res.get('failedIndex')}"
        results = res.get("results", [])
        ic_ready = sum(1 for item in results if item.get("inputConnectionReady"))
        assert len(results) == len(all_fields) and ic_ready == len(all_fields), (
            f"total={len(results)}/{len(all_fields)}, ic_ready={ic_ready}"
        )
        return f"{len(results)}/{len(all_fields)} catalog fields swept in 1 batch RPC ({res.get('elapsedMs')}ms device-side)"

    def test_e5_three_layout_globe_cycle_and_composing_switch(self) -> str:
        # Start from English QWERTY and verify fixed cycle: EN -> ZH_QWERTY -> ZH_T9 -> EN.
        self.detect_and_set_mode(False, force_probe=True)
        visited: List[str] = []
        for expected in ("zh_qwerty", "zh_t9", "en"):
            self.prep("text_multiline_default")
            self.tap_key("globe", settle_s=0.26)
            layout, chinese, inset = self._probe_layout_and_language()
            self._set_active_geometry(layout, inset)
            self.current_chinese = chinese
            actual = "en" if not chinese else ("zh_t9" if layout == "t9" else "zh_qwerty")
            visited.append(actual)
            assert actual == expected, f"globe order mismatch: expected {expected}, got {actual} (visited={visited})"

        # Switching language via Globe while composing commits typed letters literally.
        self.detect_and_set_mode(True, layout="qwerty")
        self.prep("text_multiline_default")
        self.type_keys("nihao", settle_s=0.20)
        self.tap_key("globe", settle_s=0.26)
        ed_sw = self.client.get_state(include_events=False)["editor"]
        assert not ed_sw["hasComposing"] and ed_sw["text"] == "nihao", (
            f"globe during composing must commit literal letters, got {ed_sw}"
        )
        # Re-sync detected layout after manual globe tap.
        layout, chinese, inset = self._probe_layout_and_language()
        self._set_active_geometry(layout, inset)
        self.current_chinese = chinese
        assert chinese and layout == "t9", f"expected zh_t9 after globe from zh_qwerty, got {layout}/{chinese}"
        return f"cycle={'->'.join(visited)}; composing globe->literal('nihao')->zh_t9"


def check_logcat_crashes(serial: Optional[str] = None) -> List[str]:
    cmd = ["adb"] + (["-s", serial] if serial else []) + ["logcat", "-d", "-v", "brief", "*:E"]
    proc = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, encoding="utf-8", errors="replace", timeout=15)
    return [
        line
        for line in proc.stdout.splitlines()
        if "com.copydeep.deepkey" in line or "FATAL EXCEPTION" in line or "AndroidRuntime" in line
    ]


def main(argv: Optional[List[str]] = None) -> int:
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")

    parser = argparse.ArgumentParser(description="Fast DeepKey real-device regression suite via KeySlate")
    parser.add_argument("-s", "--serial", help="ADB device serial")
    parser.add_argument("--keyslate-dir", help="Path to KeySlate repository containing tools/keyslate_driver.py")
    parser.add_argument("--screenshots", help="Optional directory to save verification screenshots")
    parser.add_argument("--report", help="Optional path to save JSON report")
    parser.add_argument("--no-fast", action="store_true", help="Disable fast_session LocalServerSocket bridge")
    args = parser.parse_args(argv)

    ks_root = _resolve_keyslate_root(args.keyslate_dir)
    sys.path.insert(0, str(ks_root))
    from tools.keyslate_driver import KeySlateClient  # noqa: E402

    adb_clear = ["adb"] + (["-s", args.serial] if args.serial else []) + ["logcat", "-c"]
    subprocess.run(adb_clear, timeout=10)

    t0 = time.monotonic()
    client = KeySlateClient(serial=args.serial)
    ss_dir = pathlib.Path(args.screenshots) if args.screenshots else None

    def run_all() -> DeepKeyRegressionRunner:
        runner = DeepKeyRegressionRunner(client, screenshot_dir=ss_dir)
        print(
            f"Connected: KeySlate v{runner.ping['appVersionName']} | fast_bridge={client.is_fast_session_active} | IME={runner.ping.get('currentIme')}",
            flush=True,
        )
        try:
            runner.run_case("A1", "中文基础拼写 + 空格选定 + 回车确认", runner.test_a1_zh_basic_space_return)
            runner.run_case("A2", "中文全拼横线内光标 + 部分选词 + 删除撤销 + caret=0零编辑", runner.test_a2_zh_in_composing_cursor_partial_select_undo)
            runner.run_case("A3", "空格轨迹板横线内钳位 + 宿主cancel_composing触发器", runner.test_a3_zh_trackpad_clamp_and_cancel_trigger)
            runner.run_case("A4", "WebView空composing折叠恢复", runner.test_a4_webview_empty_composing)
            runner.run_case("A5", "中文26键越界/选区退出 + 大小写混排 + 混输 + 串内插删", runner.test_a5_zh_selection_escape_mixed_case_english_and_mid_edit)
            runner.run_case("F1", "中文九宫格基础拼写 + 空格选定 + 回车确认", runner.test_f1_t9_basic_space_return_confirm)
            runner.run_case("F2", "中文九宫格串内点选光标 + 中间删除/插入 + 首端零IPC拦截", runner.test_f2_t9_mid_span_delete_insert_and_start_clamp)
            runner.run_case("F3", "中文九宫格轨迹板钳位 + 候选选词光标归末尾", runner.test_f3_t9_trackpad_caret_clamp_and_candidate_caret_reset)
            runner.run_case("F4", "中文九宫格简拼音节级光标对齐 + 空格前锚定不跳格", runner.test_f4_t9_abbrev_syllable_alignment_and_space_anchor)
            runner.run_case("F5", "中文九宫格显式分词符归一化 + 锁拼音/选拼音光标归尾与回退", runner.test_f5_t9_delimiter_normalization_and_pinyin_lock_caret_rules)
            runner.run_case("F6", "中文九宫格敌意宿主FIFO + 旋转恢复 + 标点连击 + 数字框回落还原", runner.test_f6_t9_hostile_fifo_rotation_punct_and_numeric_fallback)
            runner.run_case("B1", "HARD锁英文 + 数字类直落数字页 + 离框自动还原中文", runner.test_b1_hard_lock_and_number_plane)
            runner.run_case("B2", "SOFT临时英文 + 地球键回切 + 密码/邮箱/URI屏蔽AutoCaps", runner.test_b2_soft_fallback_and_caps_conflicts)
            runner.run_case("B3", "NONE保持中文（直播间无类多行/未知类0xF/URI/音标）", runner.test_b3_none_keep_chinese_edge_classes)
            runner.run_case("C1", "Return键9类标准动作（含多行SEND/DONE与直播间无类SEND）", runner.test_c1_return_standard_actions)
            runner.run_case("C2", "Return键12类边界（NO_ENTER否决/NONE/NAVIGATE/自定义文案/保留码）", runner.test_c2_return_veto_navigate_custom_reserved)
            runner.run_case("D1", "英文AutoCaps（全大写/词首/句首/样本句界）", runner.test_d1_english_autocaps)
            runner.run_case("D2", "Emoji字素簇连删（5簇零残余）", runner.test_d2_emoji_grapheme_delete)
            runner.run_case("D3a", "宿主怪癖抗压（裸终端/Termux/发后清零/Filter/maxLength）", runner.test_d3a_host_quirks_baseline)
            runner.run_case("D3b", "FIFO屏障: 拒setSelection+空getSurroundingText自动校准与撤销", runner.test_d3b_rejected_set_selection_resyncs_caret_and_undo)
            runner.run_case("D3c", "FIFO屏障: clampSelectionMax=2自动同步前缀候选", runner.test_d3c_clamped_set_selection_syncs_prefix_mode)
            runner.run_case("D3d", "FIFO屏障: 拒setSelection+全空上下文优雅降级提交原文", runner.test_d3d_unverified_null_context_falls_back_cleanly)
            runner.run_case("D3e", "FIFO屏障: 横线中段编辑拒setSelection前序校准防错删", runner.test_d3e_mid_span_edit_reconciles_rejected_set_selection)
            runner.run_case("E1", "双槽真切焦（密码框↔普通文本自动恢复中文）", runner.test_e1_dual_slot_focus_switch)
            runner.run_case("E2", "剪贴板悬浮胶囊隐私隔离（普通/密码/敏感）", runner.test_e2_clipboard_capsule_privacy)
            runner.run_case("E3", "旋转Activity真实销毁重建恢复", runner.test_e3_rotation_recreate)
            runner.run_case("E4", "全量84个KeySlate目录字段单次batch极速遍历", runner.test_e4_batch_sweep_all_84_catalog_fields)
            runner.run_case("E5", "三布局地球键固定顺序轮转 + 组词态切语言保留原文", runner.test_e5_three_layout_globe_cycle_and_composing_switch)
        finally:
            try:
                runner.detect_and_set_mode(True, force_probe=True)
            except Exception:
                pass
            try:
                client.set_clipboard(clear=True)
            except Exception:
                pass
            try:
                client.set_orientation("unspecified")
            except Exception:
                pass
            try:
                client.reset()
            except Exception:
                pass
        return runner

    if args.no_fast:
        runner = run_all()
    else:
        with client.fast_session():
            runner = run_all()

    crashes = check_logcat_crashes(args.serial)
    passed = sum(1 for r in runner.results if r["status"] == "PASS")
    failed = [r for r in runner.results if r["status"] != "PASS"]
    total_s = time.monotonic() - t0
    print(f"\n================ SUMMARY ({total_s:.1f}s) ================", flush=True)
    print(f"Total: {len(runner.results)}, Passed: {passed}, Failed/Error: {len(failed)}, LogcatErrorLines: {len(crashes)}", flush=True)
    if crashes:
        for line in crashes[:20]:
            print("  LOGCAT:", line, flush=True)
    if args.report:
        pathlib.Path(args.report).write_text(
            json.dumps({"elapsed_s": round(total_s, 1), "results": runner.results, "logcat_errors": crashes[:50]}, ensure_ascii=False, indent=2),
            encoding="utf-8",
        )
    return 0 if not failed and not crashes else 1


if __name__ == "__main__":
    raise SystemExit(main())
