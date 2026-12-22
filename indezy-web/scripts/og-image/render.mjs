// Renders og-image.html and og-image-en.html into src/assets/brand/og-image.png and og-image-en.png, the 1200 × 630
// cards link previews show (see docs/features.md#presentation-page). Run from indezy-web after a theme or copy change:
//   node scripts/og-image/render.mjs
// PLAYWRIGHT_CHROMIUM points at another Chromium when Playwright's own is not installed.
import { chromium } from 'playwright';
import { fileURLToPath } from 'node:url';

const variants = [
  { html: './og-image.html', output: '../../src/assets/brand/og-image.png' },
  { html: './og-image-en.html', output: '../../src/assets/brand/og-image-en.png' }
];

const browser = await chromium.launch(process.env.PLAYWRIGHT_CHROMIUM ? { executablePath: process.env.PLAYWRIGHT_CHROMIUM } : {});
const page = await browser.newPage({ viewport: { width: 1200, height: 630 } });
for (const variant of variants) {
  const html = fileURLToPath(new URL(variant.html, import.meta.url));
  const output = fileURLToPath(new URL(variant.output, import.meta.url));
  await page.goto(`file://${html}`);
  await page.evaluate(() => document.fonts.ready);
  await page.screenshot({ path: output });
  console.log(`OG image written to ${output}`);
}
await browser.close();
