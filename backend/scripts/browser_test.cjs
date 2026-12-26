/* Use scripts.web_smoke for isolated local tests. Direct execution uses the configured API. */
const { chromium } = require('../frontend/node_modules/playwright');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const output = process.env.QA_OUTPUT_DIR
  ? path.resolve(process.env.QA_OUTPUT_DIR)
  : path.resolve(__dirname, '../artifacts');
const base = process.env.FRONTEND_URL || 'http://127.0.0.1:5173';

async function main() {
  fs.mkdirSync(output, { recursive: true });
  const browser = await chromium.launch({ headless: true, ...(process.env.CHROMIUM_EXECUTABLE ? { executablePath: process.env.CHROMIUM_EXECUTABLE } : {}) });
  const errors = [];
  const results = {};
  const measure = process.env.CAMPUS_WEB_COVERAGE === '1';
  const coverage = measure ? require('../frontend/node_modules/istanbul-lib-coverage').createCoverageMap({}) : null;
  async function capture(tab) {
    if (!coverage) return;
    const counters = await tab.evaluate(() => globalThis.__coverage__);
    assert(counters && Object.keys(counters).length, 'Coverage bundle required');
    coverage.merge(counters);
  }
  try {
    const context = await browser.newContext({ baseURL: base, viewport: { width: 1440, height: 950 }, permissions: ['clipboard-read', 'clipboard-write'] });
    const page = await context.newPage();
    page.on('pageerror', error => errors.push(error.message));
    await page.goto(base);
    await page.getByRole('textbox', { name: '输入你的校园问题' }).waitFor();
    assert(await page.getByRole('button', { name: '发送问题', exact: true }).isDisabled());
    await page.screenshot({ path: path.join(output, 'home-desktop.png'), fullPage: true });
    // 自绘下拉：展开、键盘关闭、桌面端侧栏收起与展开
    await page.getByRole('button', { name: '问答资料范围' }).click();
    await page.getByRole('listbox', { name: '问答资料范围' }).waitFor();
    await page.waitForTimeout(300);
    await page.screenshot({ path: path.join(output, 'picker-composer.png') });
    await page.keyboard.press('Escape');
    await page.getByRole('listbox', { name: '问答资料范围' }).waitFor({ state: 'hidden' });
    await page.getByRole('button', { name: '收起导航' }).click();
    await page.waitForFunction(() => document.querySelector('.sidebar')?.classList.contains('is-collapsed'));
    await page.waitForTimeout(350);
    assert.equal(await page.locator('.sidebar').evaluate(el => Math.round(el.getBoundingClientRect().width)), 0);
    await page.screenshot({ path: path.join(output, 'home-collapsed.png'), fullPage: true });
    await page.getByRole('button', { name: '展开导航' }).click();
    await page.waitForFunction(() => !document.querySelector('.sidebar')?.classList.contains('is-collapsed'));
    results.picker_and_sidebar_collapse = true;
    await page.getByRole('button', { name: '浏览资料目录' }).click();
    await page.waitForFunction(() => { const images = [...document.querySelectorAll('.source-book img')]; return images.length === 3 && images.every(image => image.complete && image.naturalWidth > 0); });
    await page.screenshot({ path: path.join(output, 'library-desktop.png'), fullPage: true });
    // 自绘下拉：目录页按来源筛选，再还原
    await page.getByRole('button', { name: '筛选资料来源' }).click();
    await page.waitForTimeout(300);
    await page.screenshot({ path: path.join(output, 'picker-filter.png') });
    await page.getByRole('option', { name: /新学期班车运行表/ }).click();
    await page.waitForFunction(() => document.querySelectorAll('.document-row').length === 1);
    await page.getByRole('button', { name: '筛选资料来源' }).click();
    await page.getByRole('option', { name: /全部来源/ }).click();
    assert(await page.locator('.document-row').count() > 1);
    results.source_picker_filters = true;
    await page.getByRole('textbox', { name: '搜索制度或关键词' }).fill('班车');
    await page.getByRole('button', { name: /新学期班车运行表.*千字符/ }).click();
    await page.getByRole('dialog', { name: '资料原文' }).locator('table').waitFor();
    assert(await page.locator('.reader-dialog').innerText().then(text => text.includes('21:00')));
    const pdf = await context.request.get('/api/sources/shuttle_20260907/pdf');
    if (process.argv.includes('--snapshot-only')) {
      assert.equal(pdf.status(), 404);
      assert.match((await pdf.json()).detail, /PDF/);
    } else {
      assert.equal(pdf.status(), 200);
      assert((await pdf.body()).subarray(0, 4).toString() === '%PDF');
    }
    await page.screenshot({ path: path.join(output, 'reader-desktop.png'), fullPage: true });
    await page.getByRole('button', { name: '关闭原文' }).click();
    await page.getByRole('textbox', { name: '搜索制度或关键词' }).fill('不存在的政策关键词');
    assert(await page.getByText('没有找到匹配的资料').isVisible());
    await page.getByRole('button', { name: '清除筛选' }).click();
    await page.getByRole('button', { name: '新对话', exact: true }).click();
    results.library = true;
    results.pdf_status = pdf.status();

    // Small talk goes to the model but must not open the handbook: no research card, no source chips.
    await page.getByRole('textbox', { name: '输入你的校园问题' }).fill('你好！');
    await page.getByRole('button', { name: '发送问题', exact: true }).click();
    await page.getByRole('button', { name: '停止生成' }).waitFor({ state: 'hidden', timeout: 120000 });
    const greeting = page.locator('.answer').last();
    assert((await greeting.locator('.markdown').innerText()).trim().length > 0);
    assert.equal(await greeting.locator('.answer-error').count(), 0);
    assert.equal(await greeting.locator('.research').count(), 0);
    assert.equal(await greeting.locator('.citation-list').count(), 0);
    await page.locator('.conversation-row.active').hover();
    await page.locator('.conversation-row.active').getByRole('button', { name: /^删除/ }).click();
    await page.getByRole('button', { name: '删除', exact: true }).click();
    await page.getByRole('heading', { name: '徐小海 Agent' }).waitFor();
    assert.equal(await page.locator('.answer').count(), 0);
    results.greeting_and_delete = true;

    if (process.argv.includes('--live')) {
      await page.getByRole('button', { name: '问答资料范围' }).click();
      await page.getByRole('option', { name: /2026学生版手册/ }).click();
      assert((await page.locator('.picker-value').first().innerText()).includes('2026学生版手册'));
      await page.getByRole('textbox', { name: '输入你的校园问题' }).fill('2026学生手册中，蓝桥杯全国赛和江苏省赛分别属于什么级别？请简要回答。');
      await page.getByRole('button', { name: '发送问题', exact: true }).click();
      await page.getByRole('button', { name: '停止生成' }).waitFor({ state: 'hidden', timeout: 180000 });
      const answer = page.locator('.answer').last();
      assert((await answer.innerText()).includes('一级乙等'));
      assert((await answer.innerText()).includes('二级'));
      assert(await answer.locator('.citation-inline').count() > 0);
      assert.equal(await answer.locator('.answer-error').count(), 0);
      assert(!(await answer.innerText()).includes('current_policy_status'));
      await page.screenshot({ path: path.join(output, 'answer-desktop.png'), fullPage: true });
      await answer.getByRole('button', { name: '复制回答' }).click();
      assert((await page.evaluate(() => navigator.clipboard.readText())).includes('资料来源'));
      await answer.getByRole('button', { name: '回答有帮助' }).click();
      await page.waitForFunction(() => document.querySelector('[aria-label="回答有帮助"]')?.classList.contains('selected'));
      const count = await answer.locator('.citation-inline').count();
      await answer.locator('.citation-inline').first().click();
      await page.getByRole('dialog', { name: '资料原文' }).waitFor();
      await page.locator('.reader-content .source-block').first().waitFor();
      await page.screenshot({ path: path.join(output, 'citation-desktop.png'), fullPage: true });
      await page.getByRole('button', { name: '关闭原文' }).click();
      const hash = new URL(page.url()).hash;
      await page.reload();
      await page.locator('.answer .citation-inline').first().waitFor();
      assert.equal(new URL(page.url()).hash, hash);
      assert.equal(await page.locator('.answer .citation-inline').count(), count);
      const conversation = page.locator('.conversation-row.active');
      await conversation.hover();
      await conversation.getByRole('button', { name: /^重命名/ }).click();
      await page.getByRole('textbox', { name: '对话名称' }).fill('浏览器验收：蓝桥杯');
      await page.getByRole('button', { name: '保存', exact: true }).click();
      await page.locator('.conversation-row.active').getByRole('button', { name: '浏览器验收：蓝桥杯', exact: true }).waitFor();
      await page.getByRole('textbox', { name: '搜索对话' }).fill('浏览器验收');
      assert.equal(await page.locator('.conversation-row').count(), 1);
      await page.getByRole('textbox', { name: '搜索对话' }).fill('');
      results.real_answer_citations_feedback_persistence = true;
      results.rename_and_history_search = true;
    }

    const mobileContext = await browser.newContext({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true, reducedMotion: 'reduce' });
    const mobile = await mobileContext.newPage();
    mobile.on('pageerror', error => errors.push(error.message));
    await mobile.goto(base);
    await mobile.getByRole('textbox', { name: '输入你的校园问题' }).waitFor();
    assert.equal(await mobile.evaluate(() => document.body.scrollWidth), 390);
    await mobile.screenshot({ path: path.join(output, 'home-mobile.png'), fullPage: true });
    await mobile.getByRole('button', { name: '打开导航' }).click();
    await mobile.getByRole('button', { name: '切换主题' }).click();
    await mobile.getByRole('button', { name: '收起导航' }).click();
    await mobile.waitForFunction(() => !document.querySelector('.sidebar')?.classList.contains('is-open'));
    await mobile.screenshot({ path: path.join(output, 'home-mobile-dark.png'), fullPage: true });
    assert.equal(await mobile.evaluate(() => document.documentElement.dataset.theme), 'dark');
    await capture(mobile);
    await mobile.reload();
    await mobile.getByRole('textbox', { name: '输入你的校园问题' }).waitFor();
    assert.equal(await mobile.evaluate(() => document.documentElement.dataset.theme), 'dark');
    await mobile.getByRole('button', { name: '浏览资料目录' }).click();
    await mobile.getByRole('textbox', { name: '搜索制度或关键词' }).fill('班车');
    await mobile.getByRole('button', { name: /新学期班车运行表.*千字符/ }).click();
    await mobile.locator('.reader-dialog table').waitFor();
    const dimensions = await mobile.locator('.reader-dialog').evaluate(el => ({ width: el.getBoundingClientRect().width, scroll: el.scrollWidth }));
    assert(dimensions.scroll <= dimensions.width + 1);
    await mobile.screenshot({ path: path.join(output, 'reader-mobile-dark.png'), fullPage: true });
    results.mobile_dark_tables_no_horizontal_overflow = true;
    results.browser_errors = errors;
    assert.deepEqual(errors, []);
    if (coverage) {
      await capture(page);
      await capture(mobile);
      const files = Object.fromEntries(coverage.files().sort().map(name => {
        assert(/^src\/[\w./-]+\.tsx?$/.test(name));
        return [name, coverage.fileCoverageFor(name).toSummary().toJSON()];
      }));
      fs.writeFileSync(path.join(output, 'web-coverage.json'), JSON.stringify({
        total: coverage.getCoverageSummary().toJSON(), files
      }, null, 2));
    }
    fs.writeFileSync(path.join(output, 'browser-test.json'), JSON.stringify(results, null, 2));
    console.log(JSON.stringify(results, null, 2));
  } finally { await browser.close(); }
}
main().catch(error => { console.error(error); process.exitCode = 1; });
