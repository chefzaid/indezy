import { test as base, expect } from '@playwright/test';

/**
 * Every E2E test, failing when Angular warns of a list showing an item twice (NG0955: a message sent shown twice) or of
 * a value changed after the page was checked (NG0100): bugs no assertion of the test looks for.
 */
export const test = base.extend<{ angularWarnings: void }>({
  angularWarnings: [async ({ page }, use) => {
    const warned: string[] = [];
    page.on('console', message => {
      const text = message.text();
      if (/NG0955|NG0100/.test(text)) {
        warned.push(text.slice(0, 300));
      }
    });
    await use();
    expect(warned, 'Angular warnings').toEqual([]);
  }, { auto: true }]
});

export { expect };
