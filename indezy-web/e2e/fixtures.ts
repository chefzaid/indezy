import { test as base, expect } from '@playwright/test';

/**
 * Every E2E test, failing when Angular warns of a list showing an item twice (NG0955: a message sent shown twice) or of
 * a value changed after the page was checked (NG0100), or when an error goes unhandled (Angular's ERROR, an uncaught
 * exception): bugs no assertion of the test looks for. The development server's chunks loaded anew are no bug of the app.
 */
export const test = base.extend<{ angularWarnings: void }>({
  angularWarnings: [async ({ page }, use) => {
    const warned: string[] = [];
    page.on('console', message => {
      const text = message.text();
      const unhandled = message.type() === 'error' && text.startsWith('ERROR') && !text.includes('Failed to fetch dynamically imported module');
      if (/NG0955|NG0100/.test(text) || unhandled) {
        warned.push(text.slice(0, 300));
      }
    });
    page.on('pageerror', error => warned.push(`Uncaught: ${error.message.slice(0, 300)}`));
    await use();
    expect(warned, 'Angular warnings and unhandled errors').toEqual([]);
  }, { auto: true }]
});

export { expect };
