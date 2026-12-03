import { expect, test } from './fixtures';
import { mockFeed, offer } from './helpers/offer-feed';
import { mockWorkspaceSession } from './helpers/workspace';

const leo = { handle: 'leo_m', firstName: 'Léo', lastName: 'Martin', avatar: null, headline: 'Data engineer', stack: [], city: null,
  remote: false, availability: null, availabilityDate: null, languages: [], verified: false };
const post = (id: number) => ({ id, text: 'Retour sur #Kafka en prod. '.repeat(8), tags: ['kafka'], createdAt: new Date().toISOString(), own: false,
  likes: 2, liked: false, comments: 1, commentsClosed: false, edited: false, bookmarked: false, repostOf: null, reposts: 0, repostsOff: false,
  kind: 'POST', details: null, answerCommentId: null, poll: null, taken: null, reactions: [], myReaction: null, preview: null, author: leo });

for (const width of [1280, 390]) {
  test(`keeps what the keyboard reaches out from under the network's row of tabs (${width}px)`, async ({ page }) => {
    await page.setViewportSize({ width, height: 700 });
    await mockWorkspaceSession(page, 'en');
    await page.route('**/api/users/capabilities', route => route.fulfill({ json: { admin: false, features: { SOCIAL_NETWORK: true } } }));
    await page.route(/\/api\/network\/tags\/kafka(\?.*)?$/, route => route.fulfill({ json: { tag: 'kafka', followed: false,
      posts: { posts: Array.from({ length: 20 }, (_, index) => post(index + 1)), page: 0, more: false }, members: [leo] } }));
    await page.route('**/api/network/events**', route => route.fulfill({ json: { meetups: [] } }));

    await page.goto('/network/tags/kafka');
    await expect(page.locator('[data-post="20"]')).toBeVisible();
    await page.locator('.app-main-content').evaluate(element => element.scrollTo(0, element.scrollHeight));
    // Going back up, a browser scrolls the next focus to the nearest edge (Firefox, Safari): the top, where the row is held.
    const link = page.locator('[data-post="3"] [data-post-permalink]');
    await link.evaluate(element => element.scrollIntoView({ block: 'start' }));
    const row = (await page.locator('app-network-nav').boundingBox())!;
    expect((await link.boundingBox())!.y).toBeGreaterThanOrEqual(row.y + row.height);
  });
}

for (const width of [1280, 390]) {
  test(`keeps what the keyboard reaches out from under the offers' selection bar (${width}px)`, async ({ page }) => {
    await page.setViewportSize({ width, height: 700 });
    await mockFeed(page, 'en');
    await page.route(/\/api\/offers(\?.*)?$/, route => route.fulfill({ json: { content: Array.from({ length: 12 }, (_, index) => offer(index + 1)),
      page: 0, size: 20, totalElements: 12, totalPages: 1, distanceAvailable: false, matchAvailable: false } }));

    await page.goto('/offers');
    const cards = page.locator('[data-offer]');
    await expect(cards).toHaveCount(12);
    await cards.first().getByRole('checkbox').check();
    const bar = page.locator('app-offer-selection-bar');
    await expect(bar).toBeVisible();
    await page.locator('.app-main-content').evaluate(element => element.scrollTo(0, 0));
    // Going down, the next focus scrolls to the bottom edge, where the bar is held.
    const target = cards.nth(7).getByRole('checkbox');
    await target.evaluate(element => element.scrollIntoView({ block: 'end' }));
    const held = (await bar.boundingBox())!;
    const reached = (await target.boundingBox())!;
    expect(reached.y + reached.height).toBeLessThanOrEqual(held.y);
  });
}

test('keeps what the keyboard reaches out from under the messenger corner (1280px)', async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 700 });
  await mockFeed(page, 'en');
  await page.route('**/api/users/capabilities', route => route.fulfill({ json: { admin: false, features: { SOCIAL_NETWORK: true } } }));
  await page.route('**/api/network/conversations/unread', route => route.fulfill({ json: { conversations: 0 } }));
  await page.route('**/api/network/notifications/unread', route => route.fulfill({ json: { unread: 0 } }));
  await page.route('**/api/network/conversations?**', route => route.fulfill({ json: [] }));
  await page.route(/\/api\/offers(\?.*)?$/, route => route.fulfill({ json: { content: Array.from({ length: 12 }, (_, index) => offer(index + 1)),
    page: 0, size: 20, totalElements: 12, totalPages: 1, distanceAvailable: false, matchAvailable: false } }));

  await page.goto('/offers');
  const cards = page.locator('[data-offer]');
  await expect(cards).toHaveCount(12);
  const head = page.locator('[data-messenger-dock] [data-dock-toggle]');
  await expect(head).toBeVisible();
  // The corner's head rests on the bottom edge of every page: going down, the next focus scrolls just above it.
  await expect.poll(() => page.locator('.app-main-content').evaluate(element => element.style.scrollPaddingBottom)).not.toBe('');
  await page.locator('.app-main-content').evaluate(element => element.scrollTo(0, 0));
  const target = cards.nth(7).getByRole('checkbox');
  await target.evaluate(element => element.scrollIntoView({ block: 'end' }));
  const held = (await head.boundingBox())!;
  const reached = (await target.boundingBox())!;
  expect(reached.y + reached.height).toBeLessThanOrEqual(held.y);
});

test('keeps what the keyboard reaches out from under the button that writes a post (390px)', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 700 });
  await mockWorkspaceSession(page, 'en');
  await page.route('**/api/users/capabilities', route => route.fulfill({ json: { admin: false, features: { SOCIAL_NETWORK: true } } }));
  await page.route('**/api/network/feed?**', route => route.fulfill({ json: { posts: Array.from({ length: 20 }, (_, index) => post(index + 1)),
    page: 0, more: false } }));

  await page.goto('/network');
  await expect(page.locator('[data-post="20"]')).toBeAttached();
  const fab = page.locator('[data-composer-fab]');
  await expect(fab).toBeVisible();
  await expect.poll(() => page.locator('.app-main-content').evaluate(element => element.style.scrollPaddingBottom)).not.toBe('');
  await page.locator('.app-main-content').evaluate(element => element.scrollTo(0, 0));
  // Going down, the next focus scrolls to the bottom edge, where the button floats.
  const link = page.locator('[data-post="8"] [data-post-permalink]');
  await link.evaluate(element => element.scrollIntoView({ block: 'end' }));
  const floating = (await fab.boundingBox())!;
  const reached = (await link.boundingBox())!;
  expect(reached.y + reached.height).toBeLessThanOrEqual(floating.y);
});
