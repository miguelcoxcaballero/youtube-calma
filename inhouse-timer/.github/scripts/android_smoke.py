#!/usr/bin/env python3
"""Open the built Inhouse Timer APK on an emulator and prove it really works.

Checks, in order: the APK installs and opens its own page; the switch starts
studying and the foreground service shows the ongoing notification; the timer
keeps running with the screen off; the notification's Pause button stops it;
the widget provider and the updater's own provider class are registered; the
updater settings (UpdateActivity) render for this app. Screenshots, UI dumps,
dumpsys output and logcat are kept for the workflow artifact.

Usage: android_smoke.py APK [--catalog-optional]
  --catalog-optional  a manual update check that cannot read updates/B.json
                      (repository not public yet) is reported, not fatal.
"""
import re
import shutil
import subprocess
import sys
import time
from pathlib import Path
from xml.etree import ElementTree

PACKAGE = 'com.inhouse.timer'
OUT = Path('android-evidence')


def adb(*args, check=True):
    return subprocess.run(['adb', *args], check=check, capture_output=True, text=True)


def screen(name, retries=3):
    """Screenshot plus the visible text from uiautomator (WebView text included).

    A busy emulator sometimes puts another app's «isn't responding» dialog
    over the screen: that is the system's, so answer «Wait» and look again."""
    text = capture(name)
    if retries and re.search(r"isn.t responding", text) and tap_if_present(OUT / f'{name}.xml', 'Wait'):
        print(f'{name}: dismissed a system "isn\'t responding" dialog')
        time.sleep(3)
        return screen(name, retries - 1)
    return text


def tap_if_present(dump, label):
    try:
        tap(dump, label)
        return True
    except (SystemExit, OSError, ElementTree.ParseError):
        return False


def ocr(name, *extra):
    """OCR of the screenshot and of its negative (white text on the notification)."""
    png = OUT / f'{name}.png'
    neg = OUT / f'{name}-neg.png'
    if shutil.which('convert'):
        subprocess.run(['convert', str(png), '-alpha', 'off', '-colorspace', 'Gray', '-negate', str(neg)], check=False)
    out = ''
    for image in (png, neg):
        if image.exists():
            out += subprocess.run(['tesseract', str(image), '-', *extra], capture_output=True, text=True).stdout + '\n'
    return out


def capture(name):
    adb('shell', 'screencap', '-p', f'/sdcard/{name}.png')
    adb('pull', f'/sdcard/{name}.png', str(OUT / f'{name}.png'))
    for _ in range(4):
        adb('shell', 'rm', '-f', '/sdcard/ui.xml', check=False)
        adb('shell', 'uiautomator', 'dump', '--compressed', '/sdcard/ui.xml', check=False)
        if adb('pull', '/sdcard/ui.xml', str(OUT / f'{name}.xml'), check=False).returncode == 0:
            try:
                root = ElementTree.parse(OUT / f'{name}.xml').getroot()
            except ElementTree.ParseError:
                continue
            text = ' '.join(node.get('text', '') + ' ' + node.get('content-desc', '') for node in root.iter('node'))
            text += ' ' + ' '.join(ocr(name).split())
            (OUT / f'{name}.txt').write_text(text, encoding='utf-8')
            return text
        time.sleep(3)
    # A live chronometer can keep the notification shade from ever being idle,
    # so uiautomator gives up there: fall back to OCR of the screenshot alone.
    text = ' '.join(ocr(name).split())
    (OUT / f'{name}.txt').write_text(text, encoding='utf-8')
    return text


def wait_for(name, pattern, seconds=90):
    deadline = time.time() + seconds
    text = ''
    while time.time() < deadline:
        text = screen(name)
        if re.search(pattern, text, re.I):
            return text
        time.sleep(4)
    raise SystemExit(f'{name}: expected {pattern!r} on screen, saw: {text[:600]!r}')


def tap(dump, label):
    # Prefer what can be tapped: "Estudio" is also the label of today's totals.
    nodes = [n for n in ElementTree.parse(dump).getroot().iter('node')
             if label in (n.get('text', ''), n.get('content-desc', ''))]
    nodes.sort(key=lambda n: n.get('clickable') != 'true')
    for node in nodes[:1]:
            x1, y1, x2, y2 = map(int, re.findall(r'\d+', node.get('bounds', '')))
            adb('shell', 'input', 'tap', str((x1 + x2) // 2), str((y1 + y2) // 2))
            return
    raise SystemExit(f'{label!r} is not on screen')


def tap_text_on_screen(name, word):
    """Tap a word found by OCR in the screenshot (the notification shade is not
    always in the UI dump)."""
    out = ocr(name, 'tsv')
    for row in out.splitlines()[1:]:
        cols = row.split('\t')
        if len(cols) == 12 and cols[11].strip() == word:
            x, y, w, h = map(int, cols[6:10])
            adb('shell', 'input', 'tap', str(x + w // 2), str(y + h // 2))
            return
    raise SystemExit(f'{word!r} is not on screen ({name})')


def alive():
    return adb('shell', 'pidof', PACKAGE, check=False).stdout.strip() != ''


def service_running():
    out = adb('shell', 'dumpsys', 'activity', 'services', PACKAGE, check=False).stdout
    return 'TimerService' in out and 'isForeground=true' in out, out


def ongoing_notification():
    out = adb('shell', 'dumpsys', 'notification', '--noredact', check=False).stdout
    blocks = [b for b in out.split('NotificationRecord(') if f'pkg={PACKAGE}' in b]
    return blocks


def main(apk, catalog_optional):
    OUT.mkdir(exist_ok=True)
    adb('logcat', '-c', check=False)
    adb('install', '-r', apk)
    # Right after boot the launcher is often busy ("isn't responding"): let it settle.
    time.sleep(30)
    adb('shell', 'am', 'broadcast', '-a', 'android.intent.action.CLOSE_SYSTEM_DIALOGS', check=False)
    # The app asks for this the first time the timer starts; grant it up front.
    adb('shell', 'pm', 'grant', PACKAGE, 'android.permission.POST_NOTIFICATIONS', check=False)
    adb('shell', 'am', 'start', '-W', '-n', f'{PACKAGE}/.MainActivity')
    wait_for('1-launch', r'Añadir tiempo|Anadir tiempo|Calendario', 120)
    time.sleep(2)
    screen('1-launch')

    packages = adb('shell', 'dumpsys', 'package', PACKAGE).stdout
    (OUT / 'dumpsys-package.txt').write_text(packages, encoding='utf-8')
    # FROZEN installer rule: .update-provider has the updater's own class.
    if not re.search(r'com\.inhouse\.services\.updater\.UpdateFileProvider', packages) \
            or f'{PACKAGE}.update-provider' not in packages:
        raise SystemExit('The update provider is not registered with UpdateFileProvider')
    for permission in ('REQUEST_INSTALL_PACKAGES', 'FOREGROUND_SERVICE_SPECIAL_USE', 'POST_NOTIFICATIONS'):
        if f'android.permission.{permission}' not in packages:
            raise SystemExit(f'{permission} is missing')
    widgets = adb('shell', 'dumpsys', 'appwidget', check=False).stdout
    (OUT / 'dumpsys-appwidget.txt').write_text(widgets, encoding='utf-8')
    if f'{PACKAGE}/.TimerWidget' not in widgets and f'{PACKAGE}/com.inhouse.timer.TimerWidget' not in widgets:
        raise SystemExit('The home-screen widget is not registered')

    # Start studying with the switch (its right side, "Estudio").
    tap(OUT / '1-launch.xml', 'Estudio')
    time.sleep(4)
    running, services = service_running()
    (OUT / 'dumpsys-services.txt').write_text(services, encoding='utf-8')
    if not running:
        raise SystemExit('Starting the timer did not start the foreground service')
    if not ongoing_notification():
        raise SystemExit('No ongoing notification while the timer runs')
    wait_for('2-running', r'Estudiando', 20)

    # Screen off for a while: the service and its notification must survive.
    adb('shell', 'input', 'keyevent', 'KEYCODE_SLEEP')
    time.sleep(40)
    adb('shell', 'input', 'keyevent', 'KEYCODE_WAKEUP')
    adb('shell', 'wm', 'dismiss-keyguard', check=False)
    time.sleep(3)
    running, services = service_running()
    if not running or not alive():
        raise SystemExit('The timer did not keep running with the screen off')

    # The notification, in the app's colours, with its buttons.
    adb('shell', 'cmd', 'statusbar', 'expand-notifications')
    time.sleep(3)
    text = wait_for('3-notification', r'Estudiando', 20)
    (OUT / 'dumpsys-notification.txt').write_text('\n'.join(ongoing_notification()), encoding='utf-8')
    if 'Pausa' not in text:
        raise SystemExit('The notification has no Pause button')
    if not tap_if_present(OUT / '3-notification.xml', 'Pausa'):
        tap_text_on_screen('3-notification', 'Pausa')
    time.sleep(4)
    adb('shell', 'cmd', 'statusbar', 'collapse')
    running, _ = service_running()
    if running:
        raise SystemExit('Pause from the notification did not stop the timer')
    time.sleep(2)
    wait_for('4-paused', r'Añadir tiempo|Anadir tiempo', 20)

    # The updater settings are not exported; the emulator's root shell opens them
    # the way the menu's "Actualizaciones" does.
    adb('root', check=False)
    time.sleep(3)
    adb('wait-for-device')
    adb('shell', 'am', 'start', '-W', '-n', f'{PACKAGE}/com.inhouse.services.updater.UpdateActivity',
        '--ez', 'settings', 'true')
    wait_for('5-updater-settings', r'Check for updates', 60)
    text = wait_for('5-updater-settings', r'Inhouse Timer', 30)
    if not re.search(r'Version B', text):
        raise SystemExit('The updater settings do not show the A/B channels')
    tap(OUT / '5-updater-settings.xml', 'Check for updates')
    text = wait_for('6-updater-checked', r'No releases on version|up to date|newer than version|Update available|Could not check', 60)
    if 'Could not check' in text:
        if not catalog_optional:
            raise SystemExit('The updater could not read updates/B.json from this repository')
        print('note: the updater could not read updates/B.json yet (repository not public)')
    adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
    time.sleep(2)

    log = adb('logcat', '-d').stdout
    (OUT / 'logcat.txt').write_text(log, encoding='utf-8')
    lines = log.splitlines()
    crashes = [line for k, line in enumerate(lines) if 'FATAL EXCEPTION' in line
               and any(f'Process: {PACKAGE}' in after for after in lines[k + 1:k + 3])]
    if crashes:
        raise SystemExit('The app crashed: ' + ' | '.join(crashes[:5]))
    print('Android smoke test passed')


if __name__ == '__main__':
    try:
        main(sys.argv[1], '--catalog-optional' in sys.argv[2:])
    finally:
        OUT.mkdir(exist_ok=True)
        log = adb('logcat', '-d', check=False).stdout
        (OUT / 'logcat.txt').write_text(log, encoding='utf-8')
