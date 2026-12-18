"""Offline integration checks. Run after ./gradlew bundleViewer."""
import json
import os
from pathlib import Path
from tempfile import TemporaryDirectory

from playwright.sync_api import sync_playwright

html = Path('app/build/generated/viewer/index.html').read_text()
capture = dict(id='a'*36, app='dev.example', time=1732000000000,
               width=400, height=800, nodes=[
                   dict(key='p0.1', role='Button', x=10, y=60, w=80, h=32, named=False)])
other = dict(capture, id='b'*36, app='dev.secret')

with sync_playwright() as p, TemporaryDirectory() as folder:
    browser = p.chromium.launch(executable_path=os.getenv('CHROMIUM'))
    page = browser.new_page()
    errors = []
    page.on('pageerror', lambda e: errors.append(str(e)))
    page.set_content(html)
    assert page.locator('#boxes button').count() == 11
    assert page.locator('#results .row').count() == 5
    page.click('#overlay')
    assert page.locator('#boxes button').count() == 0
    page.click('#overlay')
    page.click('#boxes .label >> nth=0')
    assert 'TalkBack' in page.inner_text('.detail')
    page.click('#bigger')
    assert page.inner_text('#reset') == '125%'
    page.click('#compare')
    assert page.locator('#diff b').all_text_contents() == ['1', '3']
    page.click('#close')
    for width in [320,390,768,1280]:
        page.set_viewport_size({'width':width, 'height':800})
        assert page.evaluate('document.documentElement.scrollWidth <= innerWidth')
    page.evaluate('items => window.syncArchive(items, false)', [capture, other])
    assert page.inner_text('h1') == 'dev.example'
    assert page.locator('#results .row').count() == 2
    with page.expect_download() as download:
        page.click('#export')
    path = Path(folder) / 'sample.html'
    download.value.save_as(path)
    report = path.read_text()
    assert 'dev.secret' not in report and 'dev.example' in report
    offline = browser.new_page()
    offline.set_content(report)
    assert offline.inner_text('h1') == 'dev.example'
    page.click('#history')
    page.locator('#body .row').nth(2).click()
    with page.expect_file_chooser() as picker:
        page.click('#capture')
    picker.value.set_files(path)
    page.wait_for_selector('h1:text("dev.example")')
    path.write_text(html.replace('/*CAPTURE*/null',json.dumps(dict(capture, app='<script>'))))
    with page.expect_file_chooser() as picker:
        page.click('#capture')
    picker.value.set_files(path)
    page.wait_for_selector('#modalTitle:text("Cannot open report")')
    assert not errors, errors
    android = browser.new_page()
    android.on("pageerror", lambda e: errors.append(str(e)))
    android.evaluate("window.Skyfall = {begin(){window.armed=true},exportReport(id){window.exportId=id}}")
    android.set_content(html)
    android.evaluate("items => window.syncArchive(items, true)", [capture])
    android.click("#capture")
    assert not android.evaluate("!!window.armed")
    android.click("#body button")
    assert android.evaluate("window.armed")
    android.click("#export")
    assert android.evaluate("window.exportId") == capture["id"]
    assert not errors, errors
    browser.close()
print('Viewer, comparison, redaction, export and import checks passed')
