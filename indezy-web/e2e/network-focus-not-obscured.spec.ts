import { expect, test } from './fixtures';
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
