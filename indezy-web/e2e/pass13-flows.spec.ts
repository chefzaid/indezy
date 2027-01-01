import { Page } from '@playwright/test';
import { expect, test } from './fixtures';
import { emptyDashboardStats, mockWorkspaceSession } from './helpers/workspace';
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
    route.fulfill({ json: { admin, features: { SOCIAL_NETWORK: true, OFFER_FEED: true, PUBLIC_PROFILES: true } } })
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
  await page.route('**/api/network/messages/settings', route => route.fulfill({ json: { readReceipts: true, typing: true, presence: true, requests: 'EVERYONE' } }));
  await page.route('**/api/network/tags/trending', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/tags/followed', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/suggestions*', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/communities?*', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/events?*', route => route.fulfill({ json: { items: [], more: false } }));
  await page.route('**/api/network/feed/missions*', route => route.fulfill({ json: { posts: [], page: 0, more: false } }));
  await page.route('**/api/network/stream*', route => route.abort());
}

test.describe('Pass 13 extended end-to-end flows', () => {
  test('1. Admin Held Company Reviews moderation: edit & publish and reject', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page, true);

    await page.route('**/api/admin/overview', route =>
      route.fulfill({ json: { accounts: 12, activeAccounts: 10, projects: 30, offers: 100, openSupportRequests: 0, featureWorkspaces: {} } })
    );
    await page.route('**/api/admin/help-feedback', route => route.fulfill({ json: [] }));
    await page.route('**/api/admin/accounts*', route => route.fulfill({ json: [] }));
    await page.route('**/api/admin/offer-sites', route => route.fulfill({ json: { sites: [], leftOut: [], refreshEnabled: false } }));
    await page.route('**/api/admin/ai-spend', route => route.fulfill({ json: { totalUsd: 0, monthUsd: 0, byUser: [] } }));
    await page.route('**/api/admin/features', route => route.fulfill({ json: [] }));
    await page.route('**/api/admin/support/requests', route => route.fulfill({ json: [] }));
    await page.route('**/api/admin/network/reports/dashboard*', route =>
      route.fulfill({ json: { days: 30, total: 0, open: 0, openUnderADay: 0, openUnderAWeek: 0, openOlder: 0, byReason: {}, byTarget: {}, companies: [] } })
    );
    await page.route('**/api/admin/network/sanctioned', route => route.fulfill({ json: [] }));

    let heldReviews = [
      {
        id: 91,
        companyName: 'Acme Digital',
        author: PEER_CARD,
        reasons: ['NAMES_PERSON'],
        paymentRating: 4,
        processRating: 4,
        rateRating: 5,
        text: 'Great mission with John Doe.',
        pros: 'Fast invoicing',
        cons: 'Long onboarding',
        advice: 'Keep transparent rates',
        createdAt: '2026-06-01T10:00:00Z'
      },
      {
        id: 92,
        companyName: 'Beta Consulting',
        author: PEER_CARD,
        reasons: ['DEFAMATION'],
        paymentRating: 1,
        processRating: 1,
        rateRating: 1,
        text: 'Unverified accusation.',
        pros: null,
        cons: null,
        advice: null,
        createdAt: '2026-06-02T10:00:00Z'
      }
    ];
    let publishPayload: Record<string, unknown> | null = null;
    let rejectPayload: Record<string, unknown> | null = null;

    await page.route('**/api/admin/network/reports', route =>
      route.fulfill({ json: { openCount: 0, open: [], held: [], heldReviews, resolved: [] } })
    );
    await page.route('**/api/admin/network/held-reviews/91', async route => {
      publishPayload = route.request().postDataJSON() as Record<string, unknown>;
      heldReviews = heldReviews.filter(r => r.id !== 91);
      await route.fulfill({ json: { openCount: 0, open: [], held: [], heldReviews, resolved: [] } });
    });
    await page.route('**/api/admin/network/held-reviews/92', async route => {
      rejectPayload = route.request().postDataJSON() as Record<string, unknown>;
      heldReviews = heldReviews.filter(r => r.id !== 92);
      await route.fulfill({ json: { openCount: 0, open: [], held: [], heldReviews, resolved: [] } });
    });

    await page.goto('/admin');
    await page.waitForLoadState('networkidle');
    await page.getByRole('tab', { name: /moderation/i }).click();
    await expect(page.locator('[data-held-review="91"]')).toBeVisible();

    await page.locator('[data-held-review="91"] [data-held-review-text]').fill('Great mission with the tech lead.');
    await page.locator('[data-held-review="91"] [data-release-review="publish"]').click();
    await expect.poll(() => publishPayload).not.toBeNull();
    expect(publishPayload!['publish']).toBe(true);
    expect(publishPayload!['text']).toBe('Great mission with the tech lead.');

    await page.locator('[data-held-review="92"] [data-release-review="reject"]').click();
    await expect.poll(() => rejectPayload).not.toBeNull();
    expect(rejectPayload!['publish']).toBe(false);
    await expect(page.locator('[data-held-review="92"]')).toHaveCount(0);
  });

  test('2. Client External Benchmarks Glassdoor snapshot save and confirmed delete', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const client = { id: 10, companyName: 'Acme Corp', city: 'Paris', isFinal: true, freelanceId: 1, version: 1 };
    let snapshot: Record<string, unknown> | null = null;
    let savedPayload: Record<string, unknown> | null = null;
    let deleted = false;

    const benchmarksPayload = () => ({
      openData: { headcountLabel: '250-499', creationDate: '2012-01-01', conventionLabel: 'Syntec', idccCodes: ['1486'], nafCode: '6202A', egaproScore: 91, egaproYear: 2025, ess: false, societeMission: false },
      snapshot,
      realityGap: null,
      links: [{ code: 'GLASSDOOR', label: 'Glassdoor', url: 'https://www.glassdoor.fr/Search/results.htm?keyword=Acme' }]
    });

    await page.route('**/api/clients/10', route => route.fulfill({ json: client }));
    await page.route('**/api/clients/10/external-benchmarks', route => route.fulfill({ json: benchmarksPayload() }));
    await page.route('**/api/clients/10/external-benchmarks/snapshot*', async route => {
      if (route.request().method() === 'PUT') {
        savedPayload = route.request().postDataJSON() as Record<string, unknown>;
        snapshot = {
          overallRating: savedPayload['overallRating'],
          reviewCount: savedPayload['reviewCount'] ?? 42,
          recommendPercent: savedPayload['recommendPercent'] ?? 80,
          ceoApprovalPercent: null,
          cultureRating: null,
          workLifeRating: null,
          managementRating: null,
          compensationRating: null,
          sourceUrl: 'https://www.glassdoor.fr/Overview/Acme',
          notes: 'Captured in E2E',
          capturedAt: '2026-06-10T10:00:00Z'
        };
        await route.fulfill({ json: benchmarksPayload() });
      } else if (route.request().method() === 'DELETE') {
        deleted = true;
        snapshot = null;
        await route.fulfill({ status: 204 });
      }
    });

    await page.goto('/clients/10');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-external-benchmarks]')).toBeVisible();
    await expect(page.locator('[data-no-snapshot]')).toBeVisible();

    await page.locator('[data-edit-snapshot]').click();
    await page.locator('[data-snapshot-overall]').fill('4.3');
    await page.locator('[data-save-snapshot]').click();
    await expect.poll(() => savedPayload).not.toBeNull();
    expect(savedPayload!['overallRating']).toBe(4.3);
    await expect(page.locator('[data-snapshot-view]')).toContainText('4.3');

    await page.locator('[data-delete-snapshot]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => deleted).toBe(true);
    await expect(page.locator('[data-no-snapshot]')).toBeVisible();
  });

  test('3. EU Services Declaration (DES) monthly summary in Tax Calendar', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let desRequested = false;
    await page.route('**/api/invoices/tax-calendar', route =>
      route.fulfill({
        json: [
          { kind: 'DES', dueOn: '2026-06-12', monthOnly: false, covers: '2026-05', months: 1, amount: 14000 }
        ]
      })
    );
    await page.route('**/api/invoices/des/2026/5', async route => {
      desRequested = true;
      await route.fulfill({
        json: {
          year: 2026,
          month: 5,
          totalEur: 14000,
          lines: [{ buyerVatNumber: 'DE123456789', buyerName: 'Berlin Tech GmbH', amountEur: 14000 }]
        }
      });
    });

    await page.goto('/invoices');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-tax-deadline="DES"]')).toBeVisible();
    await page.locator('[data-open-des]').click();
    await expect.poll(() => desRequested).toBe(true);
    await expect(page.locator('[data-des-summary]')).toContainText('DE123456789');
    await expect(page.locator('[data-des-summary]')).toContainText('Berlin Tech GmbH');
  });

  test('4. Trainings edit (@Version) and confirmed delete', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let trainings = [
      {
        id: 51,
        title: 'CKA Kubernetes Preparation',
        provider: 'Linux Foundation',
        startsOn: '2026-04-10',
        endsOn: '2026-04-12',
        hours: 21,
        cost: 1200,
        certification: 'CKA',
        certifiedOn: '2026-04-20',
        certificationExpiresOn: '2029-04-20',
        certificationValidity: 'VALID',
        fund: 'FIF_PL',
        fundingStatus: 'TO_REQUEST',
        fundingDeadline: '2026-04-20',
        fundedAmount: 600,
        fundingDue: false,
        notes: 'Initial note',
        version: 2
      }
    ];
    let updatePayload: Record<string, unknown> | null = null;
    let deleted = false;

    await page.route('**/api/trainings', route => route.fulfill({ json: trainings }));
    await page.route('**/api/trainings/51', async route => {
      if (route.request().method() === 'PUT') {
        updatePayload = route.request().postDataJSON() as Record<string, unknown>;
        trainings = [{ ...trainings[0], title: String(updatePayload['title']), version: 3 }];
        await route.fulfill({ json: trainings[0] });
      } else if (route.request().method() === 'DELETE') {
        deleted = true;
        trainings = [];
        await route.fulfill({ status: 204 });
      }
    });

    await page.goto('/documents');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-training="51"]')).toBeVisible();

    await page.locator('[data-training="51"] button[aria-haspopup="menu"]').click();
    await page.getByRole('menuitem', { name: /edit/i }).click();
    await page.locator('[data-training-title]').fill('CKA & CKAD Mastery');
    await page.locator('[data-save-training]').click();

    await expect.poll(() => updatePayload).not.toBeNull();
    expect(updatePayload!['title']).toBe('CKA & CKAD Mastery');
    expect(updatePayload!['version']).toBe(2);
    await expect(page.locator('[data-training="51"]')).toContainText('CKA & CKAD Mastery');

    await page.locator('[data-training="51"] button[aria-haspopup="menu"]').click();
    await page.getByRole('menuitem', { name: /delete/i }).click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => deleted).toBe(true);
    await expect(page.locator('[data-training="51"]')).toHaveCount(0);
  });

  test('5. Email Templates & Pipeline Templates edit (@Version) and confirmed delete', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let emailTemplates = [
      { id: 71, name: 'Follow-up v1', subject: 'Checking in', body: 'Hello {{firstName}}', version: 3 }
    ];
    let pipelineTemplates = [
      { id: 81, name: 'ESN Fast Track', clientId: null, clientName: null, steps: [{ title: 'Intro call', checklist: ['Confirm rate'] }], version: 4 }
    ];
    let emailUpdate: Record<string, unknown> | null = null;
    let emailDeleted = false;
    let pipelineUpdate: Record<string, unknown> | null = null;
    let pipelineDeleted = false;

    await page.route('**/api/email-templates', route => route.fulfill({ json: emailTemplates }));
    await page.route('**/api/email-templates/71', async route => {
      if (route.request().method() === 'PUT') {
        emailUpdate = route.request().postDataJSON() as Record<string, unknown>;
        emailTemplates = [{ ...emailTemplates[0], name: String(emailUpdate['name']), version: 4 }];
        await route.fulfill({ json: emailTemplates[0] });
      } else if (route.request().method() === 'DELETE') {
        emailDeleted = true;
        emailTemplates = [];
        await route.fulfill({ status: 204 });
      }
    });
    await page.route('**/api/pipeline-templates', route => route.fulfill({ json: pipelineTemplates }));
    await page.route('**/api/pipeline-templates/81', async route => {
      if (route.request().method() === 'PUT') {
        pipelineUpdate = route.request().postDataJSON() as Record<string, unknown>;
        pipelineTemplates = [{ ...pipelineTemplates[0], name: String(pipelineUpdate['name']), version: 5 }];
        await route.fulfill({ json: pipelineTemplates[0] });
      } else if (route.request().method() === 'DELETE') {
        pipelineDeleted = true;
        pipelineTemplates = [];
        await route.fulfill({ status: 204 });
      }
    });

    await page.goto('/profile?tab=emails');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('app-email-templates-settings')).toContainText('Follow-up v1');

    // Edit & delete email template
    await page.locator('app-email-templates-settings .template button').first().click();
    await page.locator('app-email-templates-settings input[formControlName="name"]').fill('Follow-up v2');
    await page.locator('app-email-templates-settings button[type="submit"]').click();
    await expect.poll(() => emailUpdate).not.toBeNull();
    expect(emailUpdate!['name']).toBe('Follow-up v2');
    expect(emailUpdate!['version']).toBe(3);

    await page.locator('app-email-templates-settings .template button').nth(1).click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => emailDeleted).toBe(true);

    // Edit & delete pipeline template
    await page.locator('[data-edit-pipeline-template]').click();
    await page.locator('[data-pipeline-template-editor] input').first().fill('ESN Standard Track');
    await page.locator('[data-save-pipeline-template]').click();
    await expect.poll(() => pipelineUpdate).not.toBeNull();
    expect(pipelineUpdate!['name']).toBe('ESN Standard Track');
    expect(pipelineUpdate!['version']).toBe(4);

    await page.locator('app-pipeline-templates-settings .template-actions button').nth(1).click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => pipelineDeleted).toBe(true);
  });

  test('6. Testimonials link renew & CV Import LinkedIn recommendations', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    let renewed = false;
    let importedRecs: unknown = null;

    await page.route('**/api/testimonials', route =>
      route.fulfill({
        json: [
          {
            id: 31,
            recipientName: 'Sophie Laurent',
            recipientEmail: 'sophie@acme.test',
            authorName: null,
            authorTitle: null,
            text: null,
            status: 'REQUESTED',
            expiresAt: '2026-01-01T00:00:00Z',
            version: 1
          }
        ]
      })
    );
    await page.route('**/api/testimonials/31/renew*', async route => {
      renewed = true;
      await route.fulfill({
        json: {
          testimonial: {
            id: 31,
            recipientName: 'Sophie Laurent',
            recipientEmail: 'sophie@acme.test',
            authorName: null,
            authorTitle: null,
            text: null,
            status: 'REQUESTED',
            expiresAt: '2026-12-31T00:00:00Z',
            version: 2
          },
          token: 'renewed-token-31',
          emailed: true
        }
      });
    });
    await page.route('**/api/testimonials/import', async route => {
      importedRecs = route.request().postDataJSON();
      await route.fulfill({ json: [] });
    });
    await page.route('**/api/users/profile-import/linkedin*', async route => {
      await route.fulfill({
        json: {
          position: null,
          city: null,
          bio: null,
          dailyRate: null,
          skills: [],
          languages: [],
          certifications: [],
          positions: [],
          schools: [],
          recommendations: [
            { authorName: 'Marc Leroy', authorTitle: 'VP Engineering', text: 'Outstanding Java architect.' }
          ]
        }
      });
    });

    await page.goto('/profile?tab=publicPage');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-testimonial="31"]')).toBeVisible();
    await page.locator('[data-renew-testimonial]').click();
    await expect.poll(() => renewed).toBe(true);
    await expect(page.locator('[data-testimonial-link]')).toContainText('renewed-token-31');

    // Switch back to Personal Info tab and run LinkedIn CV Import with recommendation
    await page.getByRole('tab').first().click();
    await page.locator('[data-cv-import]').click();
    await page.locator('[data-cv-import-linkedin-file]').setInputFiles({
      name: 'linkedin-export.zip',
      mimeType: 'application/zip',
      buffer: Buffer.from('PK\x03\x04mock-zip')
    });
    await expect(page.locator('[data-cv-import-recommendation="Marc Leroy"]')).toBeVisible();
    await page.locator('[data-cv-import-apply]').click();
    await expect.poll(() => importedRecs).not.toBeNull();
  });

  test('7. Web Push registered devices, send test and confirmed revoke', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let devices = [{ id: 12, host: 'fcm.googleapis.com', createdAt: '2026-05-01T10:00:00Z' }];
    let testSent = false;
    let revoked = false;

    await page.route('**/api/users/push/subscriptions', route => route.fulfill({ json: devices }));
    await page.route('**/api/users/push/test', async route => {
      testSent = true;
      await route.fulfill({ status: 204 });
    });
    await page.route('**/api/users/push/subscriptions/12', async route => {
      revoked = true;
      devices = [];
      await route.fulfill({ status: 204 });
    });

    await page.goto('/profile?tab=notifications');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-push-device="12"]')).toBeVisible();

    await page.locator('[data-push-test]').click();
    await expect.poll(() => testSent).toBe(true);

    await page.locator('[data-push-device-remove="12"]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => revoked).toBe(true);
    await expect(page.locator('[data-push-device="12"]')).toHaveCount(0);
  });

  test('8. Contacts & Sources bulk delete + Client-scoped contact CSV import', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let contacts = [
      { id: 201, firstName: 'Alice', lastName: 'Martin', email: 'alice@acme.test', clientId: 10, clientName: 'Acme Corp', freelanceId: 1 },
      { id: 202, firstName: 'Bob', lastName: 'Durand', email: 'bob@acme.test', clientId: 10, clientName: 'Acme Corp', freelanceId: 1 }
    ];
    let sources = [
      { id: 301, name: 'Malt', type: 'JOB_BOARD', freelanceId: 1, totalProjects: 0 },
      { id: 302, name: 'Free-Work', type: 'JOB_BOARD', freelanceId: 1, totalProjects: 0 }
    ];
    let deletedContactIds: number[] = [];
    let deletedSourceIds: number[] = [];
    let clientImported = false;

    await page.route('**/api/contacts/by-freelance/*', route => route.fulfill({ json: contacts }));
    await page.route('**/api/contacts/bulk-delete', async route => {
      deletedContactIds = (route.request().postDataJSON() as { ids: number[] }).ids;
      contacts = [];
      await route.fulfill({ json: { deleted: 2, skipped: 0 } });
    });
    await page.route('**/api/sources/by-freelance/*', route => route.fulfill({ json: sources }));
    await page.route('**/api/sources/bulk-delete', async route => {
      deletedSourceIds = (route.request().postDataJSON() as { ids: number[] }).ids;
      sources = [];
      await route.fulfill({ json: { deleted: 2, skipped: 0 } });
    });
    await page.route('**/api/clients/10', route =>
      route.fulfill({ json: { id: 10, companyName: 'Acme Corp', city: 'Paris', isFinal: true, freelanceId: 1 } })
    );
    await page.route('**/api/contacts/by-client/10', route => route.fulfill({ json: [] }));
    await page.route('**/api/contacts/import/by-client/10', async route => {
      clientImported = true;
      await route.fulfill({ json: { created: 1, skipped: 0, errors: [] } });
    });

    // Contacts bulk delete
    await page.goto('/contacts');
    await page.waitForLoadState('networkidle');
    await page.locator('table.contacts-table thead mat-checkbox').click();
    await page.locator('app-list-selection-bar button[color="warn"]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => deletedContactIds.length).toBe(2);

    // Sources bulk delete
    await page.goto('/sources');
    await page.waitForLoadState('networkidle');
    await page.locator('table.sources-table thead mat-checkbox').click();
    await page.locator('app-list-selection-bar button[color="warn"]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => deletedSourceIds.length).toBe(2);

    // Client-scoped contact CSV import
    await page.goto('/clients/10');
    await page.waitForLoadState('networkidle');
    await page.getByRole('tab', { name: /contacts/i }).click();
    await page.getByRole('button', { name: /import/i }).click();
    await page.locator('mat-dialog-container textarea').fill('Claire,Moreau,claire@acme.test,,Tech Lead');
    await page.locator('mat-dialog-container button[color="primary"]').click();
    await expect.poll(() => clientImported).toBe(true);
  });

  test('9. Network conversation search & mute/archive settings', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    const msg = {
      id: 901,
      senderHandle: PEER_CARD.handle,
      sender: PEER_CARD,
      text: 'Let us discuss Kafka architecture',
      mine: false,
      deleted: false,
      edited: false,
      sentAt: '2026-06-10T09:00:00Z',
      reactions: [],
      files: [],
      replyTo: null,
      opportunity: null,
      offer: null
    };
    let conv = {
      id: 201,
      with: PEER_CARD,
      group: null,
      last: msg,
      lastMessageAt: '2026-06-10T09:00:00Z',
      unread: 0,
      muted: false,
      archived: false,
      online: true,
      request: false
    };
    const settingsCalls: Record<string, unknown>[] = [];

    await page.route('**/api/network/conversations?*', route => route.fulfill({ json: conv.archived ? [] : [conv] }));
    await page.route('**/api/network/conversations/search*', route =>
      route.fulfill({
        json: [
          { messageId: 901, conversationId: 201, with: PEER_CARD, title: 'Claire Dupont', excerpt: 'Let us discuss Kafka architecture', mine: false, sentAt: '2026-06-10T09:00:00Z' }
        ]
      })
    );
    await page.route('**/api/network/conversations/201', route =>
      route.fulfill({ json: { conversation: conv, messages: [msg], more: false, readUpTo: 901 } })
    );
    await page.route('**/api/network/conversations/201/read', route => route.fulfill({ json: conv }));
    await page.route('**/api/network/conversations/201/settings', async route => {
      const payload = route.request().postDataJSON() as Record<string, unknown>;
      settingsCalls.push(payload);
      conv = { ...conv, ...payload };
      await route.fulfill({ json: conv });
    });

    await page.goto('/network/messages');
    await page.waitForLoadState('networkidle');
    await page.locator('[data-messages-search]').fill('kafka');
    await expect(page.locator('[data-found-message="901"]')).toBeVisible();
    await page.locator('[data-found-message="901"]').click();
    await expect(page.locator('[data-thread-options]')).toBeVisible();

    await page.locator('[data-thread-options]').click();
    await page.locator('[data-thread-mute]').click();
    await expect.poll(() => settingsCalls.length).toBe(1);
    expect(settingsCalls[0]['muted']).toBe(true);

    await page.locator('[data-thread-options]').click();
    await page.locator('[data-thread-archive]').click();
    await expect.poll(() => settingsCalls.length).toBe(2);
    expect(settingsCalls[1]['archived']).toBe(true);
  });

  test('10. Network member remove follower & ESN suggestions privacy toggle', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    let followerRemoved = false;
    let esnOnParam: string | null = null;

    await page.route('**/api/network/members/workspace/page', route =>
      route.fulfill({
        json: {
          card: ME_CARD,
          own: true,
          followed: false,
          requested: false,
          followsYou: false,
          muted: false,
          blocked: false,
          privateCard: false,
          followers: 1,
          following: 0,
          sharedSkills: []
        }
      })
    );
    await page.route('**/api/network/members/workspace/about', route =>
      route.fulfill({ json: { bio: 'Staff architect', skills: ['Java'], languages: ['French'], experiences: [], education: [], certifications: [], testimonials: [], version: 1 } })
    );
    await page.route('**/api/network/members/workspace/posts*', route => route.fulfill({ json: { posts: [], page: 0, more: false } }));
    await page.route('**/api/network/members/workspace/followers*', route => route.fulfill({ json: [PEER_CARD] }));
    await page.route('**/api/network/followers/claire_d', async route => {
      followerRemoved = true;
      await route.fulfill({ status: 204 });
    });
    await page.route('**/api/network/membership/esn-suggestions*', async route => {
      esnOnParam = new URL(route.request().url()).searchParams.get('on');
      await route.fulfill({
        json: {
          joined: true,
          handle: ME_CARD.handle,
          fields: { photo: true, headline: true, stack: true, location: true, availability: true, languages: true, remote: true },
          availability: { mode: 'AUTO', date: null },
          card: ME_CARD,
          privateCard: false,
          esnSuggestions: esnOnParam === 'true',
          contactSuggestions: true
        }
      });
    });

    await page.goto('/m/workspace');
    await page.waitForLoadState('networkidle');
    await page.locator('[data-followers]').click();
    await expect(page.locator('[data-remove-follower="claire_d"]')).toBeVisible();
    await page.locator('[data-remove-follower="claire_d"]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => followerRemoved).toBe(true);

    await page.goto('/profile?tab=privacy');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-privacy-switch="esnSuggestions"]')).toBeVisible();
    await page.locator('[data-privacy-switch="esnSuggestions"] button[role="switch"]').click();
    await expect.poll(() => esnOnParam).toBe('true');
  });

  test('11. Network Saved Documents tab + Post likers & version history', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    const post = {
      id: 301,
      author: PEER_CARD,
      text: 'Updated architecture guide for 2026',
      tags: ['java'],
      kind: 'POST',
      details: null,
      files: [],
      likes: 2,
      liked: false,
      reactionCounts: { LIKE: 2 },
      myReaction: null,
      comments: 0,
      commentsClosed: false,
      reposts: 0,
      bookmarked: true,
      own: false,
      edited: true,
      createdAt: '2026-06-05T10:00:00Z'
    };

    await page.route('**/api/network/members/workspace/page', route =>
      route.fulfill({
        json: {
          card: ME_CARD,
          own: true,
          followed: false,
          requested: false,
          followsYou: false,
          muted: false,
          blocked: false,
          privateCard: false,
          followers: 0,
          following: 0,
          sharedSkills: []
        }
      })
    );
    await page.route('**/api/network/members/workspace/about', route =>
      route.fulfill({ json: { bio: 'Staff architect', skills: ['Java'], languages: ['French'], experiences: [], education: [], certifications: [], testimonials: [], version: 1 } })
    );
    await page.route('**/api/network/members/workspace/posts*', route => route.fulfill({ json: { posts: [], page: 0, more: false } }));
    await page.route('**/api/network/bookmarks?*', route =>
      route.fulfill({ json: { page: { posts: [post], page: 0, more: false }, tags: ['java'] } })
    );
    await page.route('**/api/network/bookmarks/documents*', route =>
      route.fulfill({
        json: {
          documents: [
            {
              postId: 301,
              file: { id: 901, kind: 'DOCUMENT', name: 'k8s-checklist.pdf', contentType: 'application/pdf', size: 20480, url: '/api/network/files/901' }
            }
          ],
          page: 0,
          more: false
        }
      })
    );
    await page.route('**/api/network/posts/301', route => route.fulfill({ json: post }));
    await page.route('**/api/network/posts/301/likes', route =>
      route.fulfill({ json: [{ ...PEER_CARD, reaction: 'LIKE' }] })
    );
    await page.route('**/api/network/posts/301/versions', route =>
      route.fulfill({ json: [{ text: 'Initial architecture draft for 2026', replacedAt: '2026-06-05T09:30:00Z' }] })
    );

    await page.goto('/network/saved');
    await page.waitForLoadState('networkidle');
    await page.locator('[data-saved-documents]').click();
    await expect(page.locator('[data-saved-document-list]')).toContainText('k8s-checklist.pdf');
    await expect(page.locator('[data-saved-doc-post="301"]')).toBeVisible();

    await page.goto('/network/posts/301');
    await page.waitForLoadState('networkidle');
    await page.locator('[data-likes]').click();
    await expect(page.locator('[data-likers]')).toContainText('Claire Dupont');

    await page.locator('[data-post-edited]').click();
    await expect(page.locator('[data-post-versions]')).toContainText('Initial architecture draft for 2026');
  });

  test('12. Autopilot pack dismiss, Project AI Application Pack, Quote PDF/DOCX download & Availability campaign cancel', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    let packDismissed = false;
    let projectPackGenerated = false;
    let quotePdfDownloaded = false;
    let quoteDocxDownloaded = false;
    let campaignCancelled = false;

    await page.route('**/api/dashboard/stats*', route => route.fulfill({ json: emptyDashboardStats() }));
    await page.route('**/api/ai/autopilot', route =>
      route.fulfill({
        json: {
          on: true,
          offers: [],
          drafts: [],
          packs: [
            { id: 401, offerId: 77, title: 'Staff Java Lead', company: 'Acme', subject: 'Application', message: 'Ready to start', screening: [], rate: 750 }
          ]
        }
      })
    );
    await page.route('**/api/ai/autopilot/packs/401', async route => {
      packDismissed = true;
      await route.fulfill({ status: 204 });
    });

    await page.route('**/api/projects/1', route =>
      route.fulfill({
        json: {
          id: 1,
          role: 'Principal Java Architect',
          clientId: 10,
          clientName: 'Acme Corp',
          status: 'LOST',
          lostReason: 'CLIENT_CANCELLED',
          dailyRate: 750,
          pricingKind: 'REGIE',
          freelanceId: 1,
          version: 1
        }
      })
    );
    await page.route('**/api/ai/projects/1/pack*', async route => {
      projectPackGenerated = true;
      await route.fulfill({
        json: {
          channel: 'ESN_EMAIL',
          subject: 'Java Architect — Acme Corp',
          message: 'Available next month with 10+ years of Java/Spring experience.',
          screening: [{ question: 'Availability?', answer: 'Immediate' }],
          rate: 750,
          rateReasons: ['Senior Java market rate']
        }
      });
    });

    await page.route('**/api/quotes', route =>
      route.fulfill({
        json: [
          {
            id: 501,
            number: 'DEV-2026-001',
            status: 'SENT',
            clientId: 10,
            clientName: 'Acme Corp',
            total: 15000,
            currency: 'EUR',
            validityDays: 30,
            validUntil: '2026-07-01',
            expired: false,
            version: 1
          }
        ]
      })
    );
    await page.route('**/api/quotes/501/pdf', async route => {
      quotePdfDownloaded = true;
      await route.fulfill({ status: 200, contentType: 'application/pdf', body: Buffer.from('%PDF-1.4 mock') });
    });
    await page.route('**/api/quotes/501/docx', async route => {
      quoteDocxDownloaded = true;
      await route.fulfill({
        status: 200,
        contentType: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
        body: Buffer.from('PK\x03\x04mock-docx')
      });
    });

    await page.route('**/api/contacts/availability-recipients', route =>
      route.fulfill({ json: [{ id: 201, name: 'Claire Martin', company: 'Acme Corp', email: 'claire@acme.test', related: true }] })
    );
    await page.route('**/api/contacts/emails/campaigns', route =>
      route.fulfill({
        json: [
          { id: 601, name: 'June Availability', startedAt: '2026-06-01T08:00:00Z', sent: 1, answered: 0, opportunities: 0, interviews: 0, won: 0, waiting: 3, contactIds: [201] }
        ]
      })
    );
    await page.route('**/api/contacts/emails/scheduled', route => route.fulfill({ json: [] }));
    await page.route('**/api/contacts/emails/scheduled/campaign/601', async route => {
      campaignCancelled = true;
      await route.fulfill({ status: 204 });
    });

    // 12a. Dismiss autopilot pack on dashboard
    await page.goto('/dashboard');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-autopilot-pack="401"]')).toBeVisible();
    await page.locator('[data-autopilot-pack="401"] [data-autopilot-pack-dismiss]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => packDismissed).toBe(true);

    // 12b. Project AI Application Pack + Availability campaign cancel from refused project
    await page.goto('/projects/1');
    await page.waitForLoadState('networkidle');
    await page.locator('[data-ai-pack-open]').click();
    await page.locator('[data-offer-pack-write]').click();
    await expect.poll(() => projectPackGenerated).toBe(true);
    await expect(page.locator('[data-offer-pack-message]')).toHaveValue(/Available next month/);

    await page.locator('[data-project-prospect]').click();
    await expect(page.locator('[data-campaign-cancel-waiting="601"]')).toBeVisible();
    await page.locator('[data-campaign-cancel-waiting="601"]').click();
    await page.locator('mat-dialog-container').last().locator('button[mat-flat-button]').click();
    await expect.poll(() => campaignCancelled).toBe(true);

    // 12c. Quote PDF & DOCX downloads
    await page.goto('/quotes');
    await page.waitForLoadState('networkidle');
    await page.locator('[data-quote="501"] button[aria-haspopup="menu"]').click();
    await page.getByRole('menuitem', { name: /pdf/i }).click();
    await expect.poll(() => quotePdfDownloaded).toBe(true);

    await page.locator('[data-quote="501"] button[aria-haspopup="menu"]').click();
    await page.locator('[data-quote-word]').click();
    await expect.poll(() => quoteDocxDownloaded).toBe(true);
  });
});
