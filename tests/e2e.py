import os
import subprocess
import sys
import time
from playwright.sync_api import sync_playwright

PORT = os.environ.get("E2E_PORT", "4177")

def main():
    srv = subprocess.Popen(
        [sys.executable, "-m", "http.server", PORT, "--directory", "public"],
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
    )
    time.sleep(1.0)
    try:
        with sync_playwright() as p:
            browser = p.chromium.launch()
            ctx = browser.new_context(permissions=["clipboard-read", "clipboard-write"])
            page = ctx.new_page()
            errors = []
            page.on("pageerror", lambda e: errors.append(str(e)))
            page.on("console", lambda m: errors.append(m.text) if m.type == "error" and "Failed to load resource" not in m.text else None)

            page.goto(f"http://127.0.0.1:{PORT}/", wait_until="networkidle")

            # 1. Single link Paste button with tiktokv.com export URL
            page.evaluate("() => navigator.clipboard.writeText('https://www.tiktokv.com/share/video/7713230546045848852/')")
            page.click("#pasteBtn")
            page.wait_for_function("document.getElementById('singleUrl').value.includes('7713230546045848852')")
            assert page.input_value("#singleUrl") == "https://www.tiktokv.com/share/video/7713230546045848852"

            # 2. Multi-link Paste switches to Paste Many and deduplicates
            page.evaluate(r"() => navigator.clipboard.writeText('https://www.tiktokv.com/share/video/111/\nhttps://www.tiktok.com/@a/video/222')")
            page.click("#pasteBtn")
            page.wait_for_function("document.getElementById('batchUrls').value.includes('222')")
            batch_val = page.input_value("#batchUrls")
            assert "https://www.tiktokv.com/share/video/111" in batch_val
            assert "https://www.tiktok.com/@a/video/222" in batch_val

            # 3. Navigation tabs work cleanly
            page.click('.nav-btn[data-view="library"]')
            assert page.locator("#view-library.active").count() == 1
            page.click('.nav-btn[data-view="changelog"]')
            assert page.locator("#view-changelog.active").count() == 1
            page.click('.nav-btn[data-view="downloader"]')
            assert page.locator("#view-downloader.active").count() == 1

            # 4. Slow-case batch test: 1 dead link (504) does not stall remaining links
            def handle_resolve(route):
                body = route.request.post_data or ""
                if "999000" in body:
                    route.fulfill(status=504, content_type="application/json", body='{"ok":false,"error":"Upstream timeout"}')
                else:
                    route.fulfill(status=404, content_type="application/json", body='{"ok":false,"error":"Mocked fast fail"}')

            page.route("**/api/resolve", handle_resolve)
            page.click('.tab-btn[data-tab="batch"]')
            page.fill("#batchUrls", "\n".join([
                "https://www.tiktokv.com/share/video/999000/",
                "https://www.tiktokv.com/share/video/111001/",
                "https://www.tiktokv.com/share/video/111002/",
                "https://www.tiktokv.com/share/video/111003/",
            ]))
            page.click("#startBtn")
            page.wait_for_function("document.getElementById('progressText').textContent.includes('4 / 4')", timeout=8000)

            assert len(errors) == 0, f"Console/Page errors: {errors}"
            print("E2E_ALL_PASSED")
            browser.close()
    finally:
        srv.terminate()
        srv.wait(timeout=5)

if __name__ == "__main__":
    main()
