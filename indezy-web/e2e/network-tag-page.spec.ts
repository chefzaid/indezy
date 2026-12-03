import { expect, test } from './fixtures';
import { wcagViolations } from './helpers/axe';
import { mockWorkspaceSession, themeByWidth } from './helpers/workspace';

const leo = { handle: 'leo_m', firstName: 'Léo', lastName: 'Martin', avatar: null, headline: 'Data engineer', stack: [], city: null,
  remote: false, availability: null, availabilityDate: null, languages: [], verified: false };
const post = { id: 7, text: 'Retour sur #Kafka en prod.', tags: ['kafka'], createdAt: new Date().toISOString(), own: false, likes: 2,
  liked: false, comments: 1, commentsClosed: false, edited: false, bookmarked: false, repostOf: null, reposts: 0, repostsOff: false,
  kind: 'POST', details: null, answerCommentId: null, poll: null, taken: null, reactions: [], myReaction: null, preview: null, author: leo };

for (const [language, width] of [['en', 1280], ['fr', 390]] as const) {
  test(`shows a tag's posts and members and follows it (${language}, ${width}px)`, async ({ page }) => {
    const en = language === 'en';
    await page.setViewportSize({ width, height: 900 });
    await mockWorkspaceSession(page, language);
    await themeByWidth(page, language, width);
    await page.route('**/api/users/capabilities', route => route.fulfill({ json: { admin: false, features: { SOCIAL_NETWORK: true } } }));
    let followed = false;
    const follows: string[] = [];
    await page.route('**/api/network/tags/kafka/follow', route => {
      follows.push(route.request().method());
      followed = route.request().method() === 'PUT';
      return route.fulfill({ json: followed ? ['kafka'] : [] });
    });
    await page.route(/\/api\/network\/tags\/kafka(\?.*)?$/, route => route.fulfill({ json: { tag: 'kafka', followed,
      posts: { posts: [post], page: 0, more: false }, members: [leo] } }));
    await page.route('**/api/network/events**', route => route.fulfill({ json: { meetups: [] } }));

    await page.goto('/network/tags/kafka');
    await expect(page.locator('[data-tag-page="kafka"]')).toBeVisible();
    if (width < 900) {
      // Audited in the dark theme on a phone.
      await expect(page.locator('html')).toHaveClass(/dark-theme/);
    }
    await expect(page.locator('[data-tag-posts] [data-post="7"]')).toContainText('Retour sur');
    await expect(page.locator('[data-tag-members]')).toContainText('Léo Martin');
    expect(await wcagViolations(page), 'tag page').toEqual([]);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);

    const follow = page.locator('[data-follow-tag]');
    await expect(follow).toHaveAttribute('aria-pressed', 'false');
    await follow.click();
    await expect.poll(() => follows).toEqual(['PUT']);
    await expect(follow).toHaveAttribute('aria-pressed', 'true');
    await expect(follow).toContainText(en ? 'Unfollow the tag' : 'Ne plus suivre le tag');
  });
}
