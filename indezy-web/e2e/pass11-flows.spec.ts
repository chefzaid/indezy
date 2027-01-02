import { Page } from '@playwright/test';
import { expect, test } from './fixtures';
import { mockWorkspaceSession } from './helpers/workspace';
import { mockWorkspaceData } from './helpers/workspace-data';

const ME_CARD = {
  handle: 'workspace',
  firstName: 'Workspace',
  lastName: 'Test',
  avatar: null,
  headline: 'Staff Java Architect',
  stack: ['Java', 'Angular'],
  city: 'Lyon',
  remote: true,
  availability: 'AVAILABLE',
  availabilityDate: null,
  languages: ['French', 'English'],
  verified: true
};

const PEER_CARD = {
  handle: 'claire_d',
  firstName: 'Claire',
  lastName: 'Dupont',
  avatar: null,
  headline: 'Staff Kotlin Engineer',
  stack: ['Kotlin', 'Spring'],
  city: 'Paris',
  remote: true,
  availability: 'AVAILABLE',
  availabilityDate: null,
  languages: ['French'],
  verified: true
};

async function mockNetworkBaseline(page: Page, admin = false): Promise<void> {
  await page.route('**/api/users/capabilities', route =>
    route.fulfill({ json: { admin, features: { SOCIAL_NETWORK: true } } })
  );
  await page.route('**/api/network/membership', route =>
    route.fulfill({
      json: {
        joined: true,
        handle: ME_CARD.handle,
        fields: { photo: true, headline: true, stack: true, location: true, availability: true, languages: true, remote: true },
        availability: { mode: 'AUTO', date: null },
        card: ME_CARD,
        privateCard: false,
        esnSuggestions: false,
        contactSuggestions: true
      }
    })
  );
  await page.route('**/api/network/notifications/unread', route => route.fulfill({ json: { count: 0 } }));
  await page.route('**/api/network/conversations/unread', route => route.fulfill({ json: { conversations: 0 } }));
  await page.route('**/api/network/conversations/requests', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/conversations?*', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/messages/settings', route => route.fulfill({ json: { readReceipts: true, typing: true } }));
  await page.route('**/api/network/tags/trending', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/suggestions*', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/communities?*', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/events?*', route => route.fulfill({ json: { items: [], more: false } }));
  await page.route('**/api/network/feed/missions*', route => route.fulfill({ json: { items: [], more: false } }));
  await page.route('**/api/network/stream*', route => route.abort());
}

test.describe('Pass 11 extended end-to-end flows', () => {
  test('1. Group conversation rename (@Version), remove member & leave work end-to-end', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    let groupConv = {
      id: 77,
      with: null,
      group: { title: 'Paris JVM Guild', size: 2, admin: true, members: [PEER_CARD] },
      lastMessage: null,
      unread: 0,
      muted: false,
      archived: false,
      online: false,
      closed: null,
      version: 3
    };
    let renamePayload: Record<string, unknown> | null = null;
    let removedHandle: string | null = null;
    let leftGroup = false;

    await page.route('**/api/network/conversations?*', route => route.fulfill({ json: leftGroup ? [] : [groupConv] }));
    await page.route('**/api/network/conversations/77', route =>
      route.fulfill({ json: { conversation: groupConv, messages: [], more: false } })
    );
    await page.route('**/api/network/conversations/77/read', route => route.fulfill({ json: groupConv }));
    await page.route('**/api/network/groups/77/title', async route => {
      renamePayload = route.request().postDataJSON() as Record<string, unknown>;
      groupConv = {
        ...groupConv,
        group: { ...groupConv.group, title: String(renamePayload['title']) },
        version: groupConv.version + 1
      };
      await route.fulfill({ json: groupConv });
    });
    await page.route('**/api/network/groups/77/members/claire_d*', async route => {
      removedHandle = 'claire_d';
      groupConv = {
        ...groupConv,
        group: { ...groupConv.group, size: 1, members: [] },
        version: groupConv.version + 1
      };
      await route.fulfill({ json: groupConv });
    });
    await page.route('**/api/network/groups/77/members/me', async route => {
      leftGroup = true;
      await route.fulfill({ status: 204, body: '' });
    });

    await page.goto('/network/messages/77');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-thread-group]')).toContainText('Paris JVM Guild');

    await page.locator('[data-thread-options]').click();
    await page.locator('[data-group-rename]').click();
    await page.locator('[data-group-title-field]').fill('France Java Guild');
    await page.locator('[data-group-title-save]').click();

    await expect.poll(() => renamePayload).not.toBeNull();
    expect(renamePayload!['title']).toBe('France Java Guild');
    expect(renamePayload!['version']).toBe(3);
    await expect(page.locator('[data-thread-group]')).toContainText('France Java Guild');

    await page.locator('[data-thread-options]').click();
    await page.locator('[data-group-remove-members]').hover();
    await page.locator('[data-group-remove-member="claire_d"]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => removedHandle).toBe('claire_d');

    await page.locator('[data-thread-options]').click();
    await page.locator('[data-group-leave]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => leftGroup).toBe(true);
  });

  test('2. Direct message inline edit (@Version), confirmed delete & conversation PDF export work end-to-end', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    const dmConv = {
      id: 88,
      with: PEER_CARD,
      group: null,
      lastMessage: null,
      unread: 0,
      muted: false,
      archived: false,
      online: true,
      closed: null,
      version: 1
    };
    let msg = {
      id: 501,
      mine: true,
      from: ME_CARD,
      text: 'Can we talk about the Spring Boot mission?',
      sentAt: new Date().toISOString(),
      edited: false,
      deleted: false,
      editable: true,
      replyTo: null,
      reactions: [],
      myReaction: null,
      files: [],
      preview: null,
      card: null,
      version: 2
    };
    let editPayload: Record<string, unknown> | null = null;
    let deletedMsg = false;
    let pdfRequested = false;

    await page.route('**/api/network/conversations?*', route => route.fulfill({ json: [dmConv] }));
    await page.route('**/api/network/conversations/88', route =>
      route.fulfill({ json: { conversation: dmConv, messages: [msg], more: false } })
    );
    await page.route('**/api/network/conversations/88/read', route => route.fulfill({ json: dmConv }));
    await page.route('**/api/network/conversations/88/pdf*', async route => {
      pdfRequested = true;
      await route.fulfill({ status: 200, contentType: 'application/pdf', body: '%PDF-1.4\n%%EOF\n' });
    });
    await page.route('**/api/network/messages/501*', async route => {
      if (route.request().method() === 'PUT') {
        editPayload = route.request().postDataJSON() as Record<string, unknown>;
        msg = { ...msg, text: String(editPayload['text']), edited: true, version: 3 };
        await route.fulfill({ json: msg });
      } else if (route.request().method() === 'DELETE') {
        deletedMsg = true;
        msg = { ...msg, deleted: true, editable: false, text: '' };
        await route.fulfill({ json: msg });
      }
    });

    await page.goto('/network/messages/88');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-message="501"]')).toContainText('Spring Boot mission');

    await page.locator('[data-message="501"]').hover();
    await page.locator('[data-message="501"] [data-message-edit]').click({ force: true });
    await page.locator('[data-thread-text]').fill('Updated: available Monday morning!');
    await page.locator('[data-thread-send]').click();

    await expect.poll(() => editPayload).not.toBeNull();
    expect(editPayload!['text']).toBe('Updated: available Monday morning!');
    expect(editPayload!['version']).toBe(2);
    await expect(page.locator('[data-message="501"]')).toContainText('Updated: available Monday morning!');

    await page.locator('[data-thread-options]').click();
    await page.locator('[data-thread-pdf]').click();
    await expect.poll(() => pdfRequested).toBe(true);

    await page.locator('[data-message="501"]').hover();
    await page.locator('[data-message="501"] [data-message-delete]').click({ force: true });
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => deletedMsg).toBe(true);
  });

  test('3. Network Post inline edit (@Version), preview dismiss, early poll close & delete work end-to-end', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    let post: Record<string, unknown> = {
      id: 301,
      author: ME_CARD,
      kind: 'POST',
      text: 'Check https://spring.io/blog — which JVM?',
      createdAt: new Date().toISOString(),
      own: true,
      likes: 0,
      comments: 0,
      reposts: 0,
      liked: false,
      saved: false,
      edited: false,
      commentsClosed: false,
      repostsOff: false,
      version: 4,
      preview: { url: 'https://spring.io/blog', site: 'spring.io', title: 'Spring Release', description: 'Notes' },
      poll: {
        choices: [{ text: 'Java 25', votes: 2 }, { text: 'Java 21', votes: 1 }],
        total: 3,
        myChoice: null,
        closed: false,
        endsAt: '2027-02-01T10:00:00'
      }
    };
    let editPayload: Record<string, unknown> | null = null;
    let previewDismissed = false;
    let pollClosed = false;
    let postDeleted = false;

    await page.route('**/api/network/posts/301', async route => {
      if (route.request().method() === 'GET') {
        await route.fulfill({ json: post });
      } else if (route.request().method() === 'PUT') {
        editPayload = route.request().postDataJSON() as Record<string, unknown>;
        post = { ...post, text: String(editPayload['text']), edited: true, version: Number(post['version']) + 1 };
        await route.fulfill({ json: post });
      } else if (route.request().method() === 'DELETE') {
        postDeleted = true;
        await route.fulfill({ status: 204, body: '' });
      }
    });
    await page.route('**/api/network/posts/301/preview*', async route => {
      previewDismissed = true;
      post = { ...post, preview: null, version: Number(post['version']) + 1 };
      await route.fulfill({ json: post });
    });
    await page.route('**/api/network/posts/301/poll/close*', async route => {
      pollClosed = true;
      post = {
        ...post,
        version: Number(post['version']) + 1,
        poll: { ...(post['poll'] as Record<string, unknown>), closed: true }
      };
      await route.fulfill({ json: post });
    });
    await page.route('**/api/network/posts/301/comments', route => route.fulfill({ json: [] }));

    await page.goto('/network/posts/301');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-post-preview]')).toBeVisible();

    await page.locator('[data-preview-dismiss]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => previewDismissed).toBe(true);
    await expect(page.locator('[data-post-preview]')).toHaveCount(0);

    await page.locator('[data-poll-close]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => pollClosed).toBe(true);
    await expect(page.locator('[data-poll-closed]')).toBeVisible();

    await page.locator('[data-post-actions]').click();
    await page.locator('[data-post-edit]').click();
    await page.locator('[data-post-edit-text]').fill('Edited post text with updated version');
    await page.locator('[data-post-edit-save]').click();

    await expect.poll(() => editPayload).not.toBeNull();
    expect(editPayload!['version']).toBe(6);
    await expect(page.locator('[data-post="301"]')).toContainText('Edited post text with updated version');

    await page.locator('[data-post-actions]').click();
    await page.locator('[data-post-delete]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => postDeleted).toBe(true);
  });

  test('4. Network Comment hide/unhide, pin & mark accepted answer work end-to-end', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    const questionPost = {
      id: 302,
      author: ME_CARD,
      kind: 'QUESTION',
      text: 'Best way to structure multi-tenant JPA indexes?',
      createdAt: '2026-12-20T10:00:00',
      own: true,
      likes: 0,
      comments: 1,
      reposts: 0,
      liked: false,
      saved: false,
      edited: false,
      commentsClosed: false,
      repostsOff: false,
      answerCommentId: null as number | null,
      version: 1
    };
    const comment = {
      id: 901,
      author: PEER_CARD,
      text: 'Put tenant_id first in composite indexes.',
      createdAt: '2026-12-20T11:00:00',
      own: false,
      likes: 2,
      liked: false,
      pinned: false,
      hidden: false,
      replies: []
    };
    let hiddenState: boolean | null = null;
    let pinnedCommentId: string | null = null;
    let answerCommentId: string | null = null;

    await page.route('**/api/network/posts/302', route => route.fulfill({ json: questionPost }));
    await page.route('**/api/network/posts/302/comments', route => route.fulfill({ json: [comment] }));
    await page.route('**/api/network/comments/901/hidden*', async route => {
      hiddenState = new URL(route.request().url()).searchParams.get('hidden') === 'true';
      comment.hidden = hiddenState;
      await route.fulfill({ status: 204, body: '' });
    });
    await page.route('**/api/network/posts/302/pinned-comment*', async route => {
      pinnedCommentId = new URL(route.request().url()).searchParams.get('commentId');
      comment.pinned = pinnedCommentId !== null;
      await route.fulfill({ status: 204, body: '' });
    });
    await page.route('**/api/network/posts/302/answer*', async route => {
      answerCommentId = new URL(route.request().url()).searchParams.get('commentId');
      questionPost.answerCommentId = answerCommentId ? Number(answerCommentId) : null;
      await route.fulfill({ status: 204, body: '' });
    });

    await page.goto('/network/posts/302');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-comment="901"]')).toBeVisible();

    await page.locator('[data-comment="901"] [data-comment-actions]').click();
    await page.locator('[data-comment-mark-answer]').click();
    await expect.poll(() => answerCommentId).toBe('901');
    await expect(page.locator('[data-comment-answer]')).toBeVisible();

    await page.locator('[data-comment="901"] [data-comment-actions]').click();
    await page.locator('[data-comment-pin]').click();
    await expect.poll(() => pinnedCommentId).toBe('901');
    await expect(page.locator('[data-comment-pinned]')).toBeVisible();

    await page.locator('[data-comment="901"] [data-comment-actions]').click();
    await page.locator('[data-comment-hide]').click();
    await expect.poll(() => hiddenState).toBe(true);
    await expect(page.locator('[data-comment-hidden]')).toBeVisible();

    await page.locator('[data-comment="901"] [data-comment-actions]').click();
    await page.locator('[data-comment-hide]').click();
    await expect.poll(() => hiddenState).toBe(false);
  });

  test('5. Network Community edit (@Version), member ban/unban & delete work end-to-end', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    let communityPage = {
      community: {
        slug: 'java-lyon',
        name: 'Java Lyon',
        description: 'JVM freelances in Lyon',
        members: 2,
        joined: true,
        requested: false,
        moderator: true,
        privateCommunity: false,
        version: 5
      },
      creator: true,
      moderators: [ME_CARD],
      pinnedPostId: null,
      version: 5
    };
    let members = [
      { card: ME_CARD, moderator: true },
      { card: PEER_CARD, moderator: false }
    ];
    let banned: (typeof PEER_CARD)[] = [];
    let updatePayload: Record<string, unknown> | null = null;
    let unbannedHandle: string | null = null;
    let deletedCommunity = false;

    await page.route('**/api/network/communities/java-lyon', async route => {
      if (route.request().method() === 'GET') {
        await route.fulfill({ json: communityPage });
      } else if (route.request().method() === 'PUT') {
        updatePayload = route.request().postDataJSON() as Record<string, unknown>;
        communityPage = {
          ...communityPage,
          community: {
            ...communityPage.community,
            name: String(updatePayload['name']),
            description: String(updatePayload['description'] ?? ''),
            version: communityPage.version + 1
          },
          version: communityPage.version + 1
        };
        await route.fulfill({ json: communityPage });
      } else if (route.request().method() === 'DELETE') {
        deletedCommunity = true;
        await route.fulfill({ status: 204, body: '' });
      }
    });
    await page.route('**/api/network/communities/java-lyon/posts*', route => route.fulfill({ json: { posts: [], page: 0, more: false } }));
    await page.route('**/api/network/communities/java-lyon/members', route => route.fulfill({ json: members }));
    await page.route('**/api/network/communities/java-lyon/members/claire_d', async route => {
      members = members.filter(m => m.card.handle !== 'claire_d');
      banned = [PEER_CARD];
      await route.fulfill({ status: 204, body: '' });
    });
    await page.route('**/api/network/communities/java-lyon/banned', route => route.fulfill({ json: banned }));
    await page.route('**/api/network/communities/java-lyon/banned/claire_d', async route => {
      unbannedHandle = 'claire_d';
      banned = [];
      await route.fulfill({ status: 204, body: '' });
    });

    await page.goto('/network/communities/java-lyon');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-community-page="java-lyon"]')).toContainText('Java Lyon');

    await page.locator('[data-community-manage]').click();
    await page.locator('[data-community-edit]').click();
    await page.locator('[data-community-edit-form] input').fill('Java & Kotlin Lyon');
    await page.locator('[data-community-save]').click();
    await expect.poll(() => updatePayload).not.toBeNull();
    expect(updatePayload!['version']).toBe(5);
    await expect(page.locator('[data-community-page="java-lyon"]')).toContainText('Java & Kotlin Lyon');

    await page.locator('[data-community-tab-members]').click();
    await page.locator('[data-community-remove-member="claire_d"]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect(page.locator('[data-community-member="claire_d"]')).toHaveCount(0);

    await page.locator('[data-community-tab-banned]').click();
    await page.locator('[data-community-unban="claire_d"]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => unbannedHandle).toBe('claire_d');

    await page.locator('[data-community-manage]').click();
    await page.locator('[data-community-delete]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => deletedCommunity).toBe(true);
  });

  test('6. Network Event (Meetup) edit, cancel (@Version) & comment thread work end-to-end', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    let meetup = {
      id: 41,
      title: 'Lyon Spring Boot Meetup',
      description: 'Architecture & performance talk',
      startsAt: '2027-03-15T18:30:00',
      endsAt: '2027-03-15T20:30:00',
      online: false,
      place: 'Part-Dieu, Lyon',
      link: null,
      tags: ['java', 'spring'],
      organizer: ME_CARD,
      going: 12,
      interested: 4,
      myAttendance: 'GOING',
      cancelled: false,
      editable: true,
      version: 2
    };
    let comments: Record<string, unknown>[] = [];
    let updatedTitle: string | null = null;
    let cancelVersionParam: string | null = null;
    let deletedCommentId: number | null = null;

    await page.route(/\/api\/network\/events\/41(\?|$)/, async route => {
      if (route.request().method() === 'GET') {
        await route.fulfill({ json: meetup });
      } else if (route.request().method() === 'PUT') {
        const body = route.request().postDataJSON() as Record<string, unknown>;
        updatedTitle = String(body['title']);
        meetup = { ...meetup, title: updatedTitle, version: meetup.version + 1 };
        await route.fulfill({ json: meetup });
      } else if (route.request().method() === 'DELETE') {
        cancelVersionParam = new URL(route.request().url()).searchParams.get('version');
        meetup = { ...meetup, cancelled: true, editable: false, version: meetup.version + 1 };
        await route.fulfill({ json: meetup });
      }
    });
    await page.route('**/api/network/events/41/attendees', route =>
      route.fulfill({ json: { going: [ME_CARD], interested: [PEER_CARD] } })
    );
    await page.route('**/api/network/events/41/comments', async route => {
      if (route.request().method() === 'POST') {
        const body = route.request().postDataJSON() as Record<string, unknown>;
        const created = { id: 601, author: ME_CARD, text: body['text'], createdAt: new Date().toISOString(), own: true };
        comments = [...comments, created];
        await route.fulfill({ status: 201, json: created });
      } else {
        await route.fulfill({ json: comments });
      }
    });
    await page.route('**/api/network/events/41/comments/601', async route => {
      deletedCommentId = 601;
      comments = [];
      await route.fulfill({ status: 204, body: '' });
    });

    await page.goto('/network/events/41');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-event-about]')).toContainText('Architecture & performance talk');

    await page.locator('[data-event-comment-input]').fill('Slides will be published after the talk.');
    await page.locator('[data-event-comment-submit]').click();
    await expect(page.locator('[data-event-comment="601"]')).toContainText('Slides will be published');

    await page.locator('[data-event-comment-delete="601"]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => deletedCommentId).toBe(601);

    await page.locator('[data-event-edit]').click();
    await page.locator('[data-event-title]').fill('Lyon Spring Boot 4 Meetup');
    await page.locator('[data-event-save]').click();
    await expect.poll(() => updatedTitle).toBe('Lyon Spring Boot 4 Meetup');

    await page.locator('[data-event-cancel]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => cancelVersionParam).toBe('3');
  });

  test('7. Network Idea inline edit (@Version), admin duplicate merge (@Version) & delete work end-to-end', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page, true);

    let idea10 = {
      id: 10,
      title: 'Export CRA to Excel',
      description: 'Allow XLSX export of monthly CRA',
      status: 'OPEN',
      statusNote: null,
      votes: 5,
      voted: false,
      own: true,
      author: ME_CARD,
      createdAt: '2026-12-10T10:00:00',
      mergedInto: null,
      version: 2
    };
    const idea11 = {
      id: 11,
      title: 'Multi-format CRA exports',
      description: 'PDF, CSV and XLSX',
      status: 'PLANNED',
      statusNote: null,
      votes: 14,
      voted: true,
      own: false,
      author: PEER_CARD,
      createdAt: '2026-12-01T10:00:00',
      mergedInto: null,
      version: 1
    };
    let editPayload: Record<string, unknown> | null = null;
    let mergeParams: { into: string | null; version: string | null } | null = null;
    let deletedIdea = false;

    await page.route(/\/api\/network\/ideas(\?.*)?$/, route =>
      route.fulfill({ json: { ideas: deletedIdea ? [idea11] : [idea10, idea11], page: 0, more: false, administrator: true } })
    );
    await page.route('**/api/network/ideas/10', async route => {
      if (route.request().method() === 'PUT') {
        editPayload = route.request().postDataJSON() as Record<string, unknown>;
        idea10 = { ...idea10, title: String(editPayload['title']), version: idea10.version + 1 };
        await route.fulfill({ json: idea10 });
      } else if (route.request().method() === 'DELETE') {
        deletedIdea = true;
        await route.fulfill({ status: 204, body: '' });
      } else {
        await route.fulfill({ json: idea10 });
      }
    });
    await page.route(/\/api\/network\/ideas\/10\/merge(\?|$)/, async route => {
      const sp = new URL(route.request().url()).searchParams;
      mergeParams = { into: sp.get('into'), version: sp.get('version') };
      idea10 = { ...idea10, status: 'MERGED', version: idea10.version + 1 };
      await route.fulfill({ json: { ...idea11, votes: 19 } });
    });

    await page.goto('/network/ideas');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-idea="10"]')).toBeVisible();

    await page.locator('[data-idea="10"] [data-idea-actions]').click();
    await page.locator('[data-idea-edit]').click();
    await page.locator('[data-idea-edit-title]').fill('Export CRA to XLSX');
    await page.locator('[data-idea-edit-save]').click();
    await expect.poll(() => editPayload).not.toBeNull();
    expect(editPayload!['version']).toBe(2);
    await expect(page.locator('[data-idea="10"]')).toContainText('Export CRA to XLSX');

    await page.locator('[data-idea="10"] [data-idea-actions]').click();
    await page.locator('[data-idea-merge]').click();
    await page.locator('[data-idea-merge-into]').click();
    await page.locator('mat-option').filter({ hasText: '#11' }).click();
    await page.locator('[data-idea-merge-save]').click();
    await expect.poll(() => mergeParams).not.toBeNull();
    expect(mergeParams!.into).toBe('11');
    expect(mergeParams!.version).toBe('3');

    await page.locator('[data-idea="11"] [data-idea-actions]').click();
    await page.route('**/api/network/ideas/11', async route => {
      if (route.request().method() === 'DELETE') {
        deletedIdea = true;
        await route.fulfill({ status: 204, body: '' });
      }
    });
    await page.locator('[data-idea-delete]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => deletedIdea).toBe(true);
  });

  test('8. Offer Saved Searches open -> rename (@Version synced, no self-409), update filters & delete', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let savedSearch = {
      id: 21,
      name: 'Java Remote Lyon',
      filters: { q: 'Java', skills: [], sites: [], workModes: ['REMOTE'], cities: [], regions: [], countries: [], sources: [] },
      newOffers: 3,
      emails: { frequency: 'NONE', hour: 8, language: 'EN' },
      version: 1
    };
    const putPayloads: Record<string, unknown>[] = [];
    let deleted = false;

    await page.route('**/api/offers/searches', route => route.fulfill({ json: deleted ? [] : [savedSearch] }));
    await page.route('**/api/offers/searches/21/open', async route => {
      savedSearch = { ...savedSearch, newOffers: 0, version: 2 };
      await route.fulfill({ json: savedSearch });
    });
    await page.route('**/api/offers/searches/21', async route => {
      if (route.request().method() === 'PUT') {
        const body = route.request().postDataJSON() as Record<string, unknown>;
        putPayloads.push(body);
        savedSearch = {
          ...savedSearch,
          name: String(body['name']),
          filters: body['filters'] as typeof savedSearch.filters,
          version: Number(body['version']) + 1
        };
        await route.fulfill({ json: savedSearch });
      } else if (route.request().method() === 'DELETE') {
        deleted = true;
        await route.fulfill({ status: 204, body: '' });
      }
    });
    await page.route('**/api/offers/sites*', route => route.fulfill({ json: [] }));
    await page.route('**/api/offers/regions', route => route.fulfill({ json: [] }));
    await page.route('**/api/offers/blocked-publishers*', route => route.fulfill({ json: [] }));
    await page.route('**/api/offers/hidden-words*', route => route.fulfill({ json: [] }));
    await page.route('**/api/offers/searches/alerts', route => route.fulfill({ json: { newOffers: 0 } }));
    await page.route('**/api/offers/searches/suggestions', route => route.fulfill({ json: { suggestions: [], missing: [] } }));
    await page.route(/\/api\/offers(\?.*)?$/, route =>
      route.fulfill({
        json: { content: [], page: 0, size: 20, totalElements: 0, totalPages: 0, distanceAvailable: false, matchAvailable: false }
      })
    );

    await page.goto('/offers');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-saved-search="21"]')).toContainText('Java Remote Lyon');

    // Open increments server version 1 -> 2 and updates cached search version cleanly
    await page.locator('[data-saved-search="21"] .open-search').click();
    await expect(page.locator('[data-saved-search="21"] [data-new-count]')).toHaveCount(0);

    // Rename immediately after open must forward updated version 2 (no self-inflicted 409)
    await page.locator('[data-edit-search="21"]').click();
    await page.locator('[data-rename-search]').click();
    await page.locator('mat-dialog-container input').fill('Java & Spring Remote');
    await page.locator('mat-dialog-container button[mat-flat-button]').click();

    await expect.poll(() => putPayloads.length).toBe(1);
    expect(putPayloads[0]['name']).toBe('Java & Spring Remote');
    expect(putPayloads[0]['version']).toBe(2);

    // Change query to enable Update filters, then update filters in place (version 3)
    const searchInput = page.locator('input[type="search"], input[data-offer-query], .offer-filters input').first();
    await searchInput.fill('Kotlin');
    await searchInput.press('Enter');
    await page.locator('[data-edit-search="21"]').click();
    await page.locator('[data-update-search-filters]').click();

    await expect.poll(() => putPayloads.length).toBe(2);
    expect(putPayloads[1]['version']).toBe(3);

    // Delete saved search
    await page.locator('[data-saved-search="21"] .delete-search').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => deleted).toBe(true);
  });

  test('9. CV Profiles reorder, duplicate, shared CV link revocation & delete work end-to-end', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let profiles = [
      { id: 1, name: 'Java Architect', language: 'EN', isDefault: true, archived: false, position: 0, version: 1 },
      { id: 2, name: 'Tech Lead', language: 'FR', isDefault: false, archived: false, position: 1, version: 1 }
    ];
    let shares = [
      {
        id: 70,
        recipient: 'Acme Hiring',
        layout: 'NAMED',
        active: true,
        expiresAt: '2027-02-01T00:00:00',
        revokedAt: null as string | null,
        openCount: 2,
        downloadCount: 1,
        lastOpenedAt: '2026-12-20T09:00:00',
        profileId: 1
      }
    ];
    let reorderedIds: number[] | null = null;
    let duplicated = false;
    let revokedShare = false;
    let deletedProfileId: number | null = null;

    await page.route('**/api/users/cv-profiles', route => route.fulfill({ json: profiles }));
    await page.route('**/api/users/cv-profiles/order', async route => {
      const body = route.request().postDataJSON() as { ids: number[] };
      reorderedIds = body.ids;
      profiles = [profiles[1], profiles[0]];
      await route.fulfill({ json: profiles });
    });
    await page.route('**/api/users/cv-profiles/1/duplicate', async route => {
      duplicated = true;
      profiles = [...profiles, { id: 3, name: 'Java Architect (copy)', language: 'EN', isDefault: false, archived: false, position: 2, version: 0 }];
      await route.fulfill({ status: 201, json: profiles[2] });
    });
    await page.route('**/api/users/cv-profiles/3', async route => {
      deletedProfileId = 3;
      profiles = profiles.filter(p => p.id !== 3);
      await route.fulfill({ status: 204, body: '' });
    });
    await page.route('**/api/users/cv-shares', route => route.fulfill({ json: shares }));
    await page.route('**/api/users/cv-shares/70/revoke', async route => {
      revokedShare = true;
      shares = [{ ...shares[0], active: false, revokedAt: '2026-12-30T18:00:00' }];
      await route.fulfill({ json: shares[0] });
    });
    await page.route('**/api/users/cv-file', route => route.fulfill({ status: 404, body: '' }));

    await page.goto('/profile');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-cv-profile="1"]')).toBeVisible();

    await page.locator('[data-cv-profile-down="1"]').click();
    await expect.poll(() => reorderedIds).toEqual([2, 1]);

    await page.locator('[data-cv-profile-menu="1"]').click();
    await page.locator('[data-cv-profile-duplicate]').click();
    await expect.poll(() => duplicated).toBe(true);
    await expect(page.locator('[data-cv-profile="3"]')).toBeVisible();

    await page.locator('[data-cv-profile-menu="1"]').click();
    await page.locator('[data-cv-profile-share]').click();
    await expect(page.locator('[data-cv-share="70"]')).toBeVisible();
    await page.locator('[data-cv-share-revoke="70"]').click();
    await page.locator('mat-dialog-container').last().locator('button[mat-flat-button]').click();
    await expect.poll(() => revokedShare).toBe(true);
    await page.locator('mat-dialog-container button[mat-dialog-close]').click();

    await page.locator('[data-cv-profile-menu="3"]').click();
    await page.locator('[data-cv-profile-delete]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => deletedProfileId).toBe(3);
  });

  test('10. Mission Portal link visibility toggles (@Version) & revocation work end-to-end', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let portalLinks = [
      {
        id: 55,
        label: 'Acme Client Portal',
        recipientEmail: 'pm@acme.test',
        active: true,
        openCount: 4,
        lastOpenedAt: '2026-12-28T12:00:00',
        showCras: true,
        showInvoices: true,
        showPurchaseOrders: true,
        showCompliancePack: true,
        allowTestimonial: true,
        version: 2
      }
    ];
    let patchPayload: Record<string, unknown> | null = null;
    let revoked = false;

    await page.route('**/api/projects/1', route => route.fulfill({
      json: {
        id: 1, role: 'Staff Java Engineer', dailyRate: 750, status: 'WON',
        clientId: 3, clientName: 'Acme', freelanceId: 1, startDate: '2026-01-05', techStack: 'Java', version: 1
      }
    }));
    await page.route('**/api/projects/1/portal-links', route => route.fulfill({ json: portalLinks }));
    await page.route('**/api/projects/1/portal-links/55*', async route => {
      if (route.request().method() === 'PATCH') {
        patchPayload = route.request().postDataJSON() as Record<string, unknown>;
        portalLinks = [{ ...portalLinks[0], ...patchPayload, version: 3 }];
        await route.fulfill({ json: portalLinks[0] });
      } else if (route.request().method() === 'DELETE') {
        revoked = true;
        portalLinks = [{ ...portalLinks[0], active: false }];
        await route.fulfill({ status: 204, body: '' });
      }
    });

    await page.goto('/projects/1');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-portal-links-list]')).toContainText('Acme Client Portal');

    await page.locator('[data-portal-links-list] mat-checkbox').first().click();
    await expect.poll(() => patchPayload).not.toBeNull();
    expect(patchPayload!['showCras']).toBe(false);
    expect(patchPayload!['version']).toBe(2);

    await page.locator('[data-portal-links-list] button[color="warn"]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => revoked).toBe(true);
  });

  test('11. Compliance Vault document edit/delete & pack revocation work end-to-end', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let docs = [
      {
        id: 14,
        type: 'KBIS',
        label: 'Q4 Kbis',
        fileName: 'kbis-2026.pdf',
        contentType: 'application/pdf',
        issuedOn: '2026-10-01',
        expiresOn: '2027-01-01',
        validity: 'VALID',
        version: 1
      }
    ];
    let packs = [
      {
        id: 91,
        recipient: 'ESN Compliance',
        documentIds: [14],
        active: true,
        expiresAt: '2027-02-01T00:00:00',
        revokedAt: null as string | null,
        openCount: 1
      }
    ];
    let editedLabel: string | null = null;
    let revokedPack = false;
    let deletedDoc = false;

    await page.route('**/api/compliance-documents', route => route.fulfill({ json: docs }));
    await page.route('**/api/compliance-documents/14', async route => {
      if (route.request().method() === 'PUT') {
        const body = route.request().postDataJSON() as Record<string, unknown>;
        editedLabel = String(body['label'] ?? '');
        docs = [{ ...docs[0], label: editedLabel, version: 2 }];
        await route.fulfill({ json: docs[0] });
      } else if (route.request().method() === 'DELETE') {
        deletedDoc = true;
        docs = [];
        await route.fulfill({ status: 204, body: '' });
      }
    });
    await page.route('**/api/compliance-packs', route => route.fulfill({ json: packs }));
    await page.route('**/api/compliance-packs/91/revoke', async route => {
      revokedPack = true;
      packs = [{ ...packs[0], active: false, revokedAt: '2026-12-30T18:00:00' }];
      await route.fulfill({ json: packs[0] });
    });
    await page.route('**/api/trainings*', route => route.fulfill({ json: [] }));

    await page.goto('/documents');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-document="14"]')).toContainText('Q4 Kbis');
    await expect(page.locator('[data-pack="91"]')).toContainText('ESN Compliance');

    await page.locator('[data-document="14"] button[aria-haspopup="menu"]').click();
    await page.locator('button[mat-menu-item]').filter({ hasText: /^edit/i }).or(
      page.locator('button[mat-menu-item] mat-icon', { hasText: 'edit' }).locator('..')
    ).first().click();
    await page.locator('mat-dialog-container input[formcontrolname="label"]').fill('Q4 Kbis Renewed');
    await page.locator('[data-save-document]').click();
    await expect.poll(() => editedLabel).toBe('Q4 Kbis Renewed');

    await page.locator('[data-pack="91"] [data-revoke]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => revokedPack).toBe(true);

    await page.locator('[data-document="14"] button[aria-haspopup="menu"]').click();
    await page.locator('button[mat-menu-item] mat-icon', { hasText: 'delete' }).locator('..').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => deletedDoc).toBe(true);
  });

  test('12. Season edit/close/delete + Project List CSV export & inline reversion-rate save work end-to-end', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await page.addInitScript(() => localStorage.removeItem('indezy-season'));
    await mockWorkspaceData(page, 'en');

    let seasons = [
      { id: 9, name: '2026 Hunt', startDate: '2026-01-01', endDate: null as string | null, active: true, projectCount: 1, freelanceId: 1, version: 1 }
    ];
    let updatedSeasonName: string | null = null;
    let closedSeason = false;
    let deletedSeason = false;
    let exportedCsv = false;
    let savedReversionRate: number | null = null;

    await page.route('**/api/seasons/by-freelance/*', route => route.fulfill({ json: seasons }));
    await page.route('**/api/seasons/9', async route => {
      if (route.request().method() === 'PUT') {
        const body = route.request().postDataJSON() as Record<string, unknown>;
        if (body['endDate']) {
          closedSeason = true;
          seasons = [{ ...seasons[0], endDate: String(body['endDate']), active: false, version: seasons[0].version + 1 }];
        } else {
          updatedSeasonName = String(body['name']);
          seasons = [{ ...seasons[0], name: updatedSeasonName, version: seasons[0].version + 1 }];
        }
        await route.fulfill({ json: seasons[0] });
      } else if (route.request().method() === 'DELETE') {
        deletedSeason = true;
        seasons = [];
        await route.fulfill({ status: 204, body: '' });
      }
    });
    await page.route('**/api/projects/export/csv/*', async route => {
      exportedCsv = true;
      await route.fulfill({ status: 200, contentType: 'text/csv; charset=utf-8', body: 'Role;Rate\nStaff Java;750\n' });
    });
    await page.route('**/api/freelances/1', async route => {
      if (route.request().method() === 'PUT') {
        const body = route.request().postDataJSON() as Record<string, unknown>;
        savedReversionRate = Number(body['reversionRate']);
        await route.fulfill({ json: { ...body, id: 1, version: 2 } });
      } else {
        await route.fulfill({
          json: { id: 1, firstName: 'Workspace', lastName: 'Test', email: 'workspace@indezy.test', reversionRate: 55, incomeTaxRate: 5, version: 1 }
        });
      }
    });

    await page.goto('/dashboard');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('app-season-picker')).toContainText('2026 Hunt');

    // Edit season
    await page.locator('app-season-picker button[aria-haspopup="menu"]').click();
    await page.locator('button[mat-menu-item] mat-icon', { hasText: 'edit' }).locator('..').click();
    await page.locator('mat-dialog-container input[formcontrolname="name"]').fill('2026 Q4 Hunt');
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => updatedSeasonName).toBe('2026 Q4 Hunt');

    // Close season (with confirmation dialog)
    await page.locator('app-season-picker button[aria-haspopup="menu"]').click();
    await page.locator('button[mat-menu-item] mat-icon', { hasText: 'sports_score' }).locator('..').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => closedSeason).toBe(true);

    // Delete season
    await page.locator('app-season-picker button[aria-haspopup="menu"]').click();
    await page.locator('button[mat-menu-item] mat-icon', { hasText: 'delete' }).locator('..').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => deletedSeason).toBe(true);

    // Project list CSV export & inline reversion-rate persistence
    await page.goto('/projects');
    await page.waitForLoadState('networkidle');
    await page.locator('[data-export-projects-csv]').click();
    await page.locator('button[mat-menu-item]').first().click();
    await expect.poll(() => exportedCsv).toBe(true);

    const revInput = page.locator('app-project-net-calculator-bar input[type="number"]').first();
    await revInput.fill('62');
    await revInput.dispatchEvent('change');
    await page.locator('app-project-net-calculator-bar button[mat-icon-button]').click();
    await expect.poll(() => savedReversionRate).toBe(62);
  });
});
