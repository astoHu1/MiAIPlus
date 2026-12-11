#!/usr/bin/env python3
"""Run settings UI instrumentation with synthetic fixtures; no model requests are made.

Unless --no-install is set, this replaces the installed app with the locally built APK.
Modes restore the settings they edit; `logs` reads and exports retained logs, so it is opt-in.
"""
import argparse
import math
import os
import re
import shlex
import subprocess
import sys
import tempfile
import time
from pathlib import Path


ROOT = Path(__file__).resolve().parent.parent
PACKAGE = "io.github.miaiplus"
TEST_PACKAGE = f"{PACKAGE}.test"
RUNNER = f"{PACKAGE}.SettingsUiRunner"
DEFAULT_MODES = "default,menus,plugins,prompt,numberInput"
FAILURE_TEXT = ("INSTRUMENTATION_FAILED", "INSTRUMENTATION_ABORTED", "INSTRUMENTATION_STATUS: Error")


def parse_args():
    android_home = os.environ.get("ANDROID_HOME")
    default_adb = str(Path(android_home) / "platform-tools/adb") if android_home else "adb"
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", help="ADB device serial")
    parser.add_argument("--adb", default=default_adb, help="ADB executable")
    parser.add_argument("--modes", default=DEFAULT_MODES, help="Comma-separated instrumentation modes")
    parser.add_argument("--build-type", choices=("preview", "debug"), default="preview")
    parser.add_argument("--no-install", action="store_true", help="Run the already installed APKs")
    parser.add_argument("--timeout", type=float, default=300, help="Seconds per mode (default: 300)")
    parser.add_argument("--pull-screenshots", type=Path, metavar="DIR", help="Copy screenshots to DIR")
    args = parser.parse_args()
    args.modes = [mode.strip() for mode in args.modes.split(",")]
    if any(not re.fullmatch(r"[A-Za-z0-9_][A-Za-z0-9_.-]*", mode) for mode in args.modes):
        parser.error("--modes must be a comma-separated list of nonempty mode names")
    if not math.isfinite(args.timeout) or args.timeout <= 0:
        parser.error("--timeout must be a positive number of seconds")
    return args


def run_adb(adb, *command, timeout=None):
    return subprocess.run(
        [*adb, *command], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=timeout
    )


def checked_adb(adb, *command):
    result = run_adb(adb, *command)
    output = result.stdout.decode("utf-8", errors="replace")
    if result.returncode != 0:
        raise RuntimeError(f"adb {' '.join(map(str, command))} failed ({result.returncode}): {output.strip()}")
    return output


def install_apks(adb, build_type):
    apk_dir = ROOT / "app/build/outputs/apk"
    apks = (
        apk_dir / build_type / f"app-{build_type}.apk",
        apk_dir / "androidTest" / build_type / f"app-{build_type}-androidTest.apk",
    )
    missing = [str(apk) for apk in apks if not apk.is_file()]
    if missing:
        if build_type == "preview":
            build = "./gradlew -PuiTestBuildType=preview :app:assemblePreview :app:assemblePreviewAndroidTest"
        else:
            build = "./gradlew -PsettingsUiTests=true :app:assembleDebug :app:assembleDebugAndroidTest"
        raise RuntimeError(f"Missing APKs: {', '.join(missing)}\nBuild from the repository root with:\n  {build}")
    for apk in apks:
        checked_adb(adb, "install", "-r", "-t", apk)


def force_stop(adb, package):
    try:
        run_adb(adb, "shell", "am", "force-stop", package, timeout=10)
    except (OSError, subprocess.TimeoutExpired):
        pass


def run_mode(adb, mode, timeout):
    extras = [] if mode == "default" else ["-e", mode, "true"]
    started = time.monotonic()
    try:
        result = run_adb(
            adb, "shell", "am", "instrument", "--user", "0", "-w",
            *extras, f"{TEST_PACKAGE}/{RUNNER}", timeout=timeout,
        )
    except subprocess.TimeoutExpired as exc:
        elapsed = time.monotonic() - started
        force_stop(adb, TEST_PACKAGE)
        return "TIMEOUT", elapsed, exc.output or b""

    elapsed = time.monotonic() - started
    text = result.stdout.decode("utf-8", errors="replace")
    # SettingsUiRunner reports through the "stream" result, so `am instrument -w` prints
    # its PASS/FAIL text directly rather than INSTRUMENTATION_CODE lines.
    lines = [line.strip() for line in text.splitlines()]
    passed = any(line.startswith("PASS:") for line in lines) and not any(
        line.startswith("FAIL:") or line.startswith(FAILURE_TEXT) for line in lines
    )
    return ("PASS" if passed else "FAIL"), elapsed, result.stdout


def stream_lines(lines):
    stream = [line for line in lines if line.strip() and not line.startswith("INSTRUMENTATION_")]
    return stream[:10]


def screenshot_command(as_root, action, path):
    # One remote shell string, so adb shell and adb exec-out quote it the same way.
    quoted_path = shlex.quote(path)
    if as_root:
        return (f"su -c {shlex.quote(f'{action} {quoted_path}')}",)
    return (f"run-as {PACKAGE} {action} {quoted_path}",)


def pull_from(adb, destination, directory, as_root):
    listing = run_adb(adb, "shell", *screenshot_command(as_root, "ls", directory), timeout=30)
    if listing.returncode != 0:
        return False
    names = [
        name for name in listing.stdout.decode("utf-8", errors="replace").splitlines()
        if name.endswith(".png") and "/" not in name and "\\" not in name
    ]
    complete = bool(names)
    for name in names:
        command = screenshot_command(as_root, "cat", f"{directory}/{name}")
        result = subprocess.run([*adb, "exec-out", *command], capture_output=True, timeout=30)
        if result.returncode == 0:
            (destination / name).write_bytes(result.stdout)
        else:
            complete = False
    return complete


def pull_screenshots(adb, destination):
    try:
        destination.mkdir(parents=True, exist_ok=True)
    except OSError as exc:
        print(f"NOTE: Could not create screenshot directory: {exc}")
        return
    cache = "cache/settings-ui-test"
    for directory, as_root in (
        (cache, False),
        (f"/data/data/{PACKAGE}/{cache}", True),
        (f"/data/user/0/{PACKAGE}/{cache}", True),
    ):
        try:
            if pull_from(adb, destination, directory, as_root):
                return
        except (OSError, subprocess.TimeoutExpired):
            continue
    print("NOTE: Could not pull settings UI screenshots via run-as or su.")


def main():
    args = parse_args()
    adb = [args.adb, "-s", args.serial] if args.serial else [args.adb]
    try:
        if not args.no_install:
            install_apks(adb, args.build_type)
        checked_adb(adb, "shell", "cmd", "appops", "set", PACKAGE, "10021", "allow")
        if RUNNER not in checked_adb(adb, "shell", "pm", "list", "instrumentation"):
            raise RuntimeError(f"{RUNNER} is not installed. Install the settings UI instrumentation APK.")
        log_dir = Path(tempfile.mkdtemp(prefix="settings-ui-"))
        passed = 0
        for index, mode in enumerate(args.modes):
            if index:
                force_stop(adb, PACKAGE)
                time.sleep(2)
            status, elapsed, output = run_mode(adb, mode, args.timeout)
            with (log_dir / f"{mode}.txt").open("ab") as log:
                log.write(output)
            lines = output.decode("utf-8", errors="replace").splitlines()
            details = stream_lines(lines) if status == "PASS" else lines[-15:]
            print("\n".join([f"{mode}: {status} ({elapsed:.1f}s)", *details]), flush=True)
            passed += status == "PASS"
    except (OSError, RuntimeError) as exc:
        print(exc, file=sys.stderr)
        return 1

    if args.pull_screenshots is not None:
        pull_screenshots(adb, args.pull_screenshots)
    print(f"SUMMARY: {passed}/{len(args.modes)} passed; logs in {log_dir}")
    return 0 if passed == len(args.modes) else 1


if __name__ == "__main__":
    sys.exit(main())
