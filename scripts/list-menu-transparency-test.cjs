const assert = require('node:assert/strict');
const fs = require('node:fs');
const {chromium} = require('playwright');

(async () => {
  const browser = await chromium.launch({executablePath: process.env.CHROME_PATH, args: ['--no-sandbox']});
  try {
    const page = await browser.newPage({viewport: {width: 390, height: 780}});
    await page.route('https://easybook.test/**', route => {
      const path = new URL(route.request().url()).pathname;
      if (!['/', '/editor.js'].includes(path)) return route.fulfill({status: 404, body: ''});
      return route.fulfill({path: 'app/src/main/assets/' + (path === '/' ? 'index.html' : 'editor.js')});
    });
    await page.goto('https://easybook.test');
    await page.waitForFunction(() => window.easybookRich);
    await page.evaluate(() => {
      window.calls = [];
      window.NativeStore = {call: async (name) => {
        calls.push(name);
        return {accepted: true};
      }};
    });
    await page.addScriptTag({content: fs.readFileSync(process.argv[2] || 'app/src/main/assets/native-glass/menu.js', 'utf8')});
    const trigger = page.locator('#listMore');
    const menu = page.locator('#listDialog');
    const cdp = await page.context().newCDPSession(page);
    const reduce = value => cdp.send('Emulation.setEmulatedMedia', {features: [{name: 'prefers-reduced-transparency', value}]});
    const nativeClosed = command => page.evaluate(command => {
      document.getElementById('listMore').setAttribute('aria-expanded', 'false');
      window.easybookNativeGlassClosed(command);
    }, command);
    for (const command of [false, true]) {
      await reduce('no-preference');
      await page.evaluate(() => { window.calls = []; });
      await trigger.click();
      await page.waitForFunction(() => calls.includes('ui.glass.menu'));
      // Change the preference while the bridge is still showing the native menu.
      await reduce('reduce');
      await trigger.evaluate(button => button.setAttribute('aria-expanded', 'true'));
      await page.waitForFunction(() => calls.includes('ui.glass.dismiss'));
      assert.equal(await page.evaluate(() => calls.filter(x => x === 'ui.glass.dismiss').length), 1);
      await nativeClosed(command);
      assert.equal(await menu.evaluate(el => el.open), !command);
      if (!command) {
        await page.locator('#listSortOpen').click();
        await page.keyboard.press('Escape');
        await menu.waitFor({state: 'hidden'});
      }
    }
    await trigger.click();
    await menu.waitFor({state: 'visible'});
    assert.equal(await page.evaluate(() => calls.filter(x => x === 'ui.glass.menu').length), 1);
    console.log('PASS list menu pending open, live handoff, sort, command race and reduced-mode reopen');
  } finally {
    await browser.close();
  }
})().catch(error => {console.error(error); process.exitCode = 1;});
