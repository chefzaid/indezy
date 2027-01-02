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

async function confirmDialog(page: Page): Promise<void> {
  const dialog = page.locator('mat-dialog-container').last();
  await expect(dialog).toBeVisible();
  await dialog.locator('mat-dialog-actions button').last().click();
}

async function mockNetworkBaseline(page: Page): Promise<void> {
  await page.route('**/api/users/capabilities', route =>
    route.fulfill({ json: { admin: false, features: { SOCIAL_NETWORK: true, OFFER_FEED: true, PUBLIC_PROFILES: true } } })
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
        contactSuggestions: true,
        version: 1
      }
    })
  );
  await page.route('**/api/network/notifications/unread', route => route.fulfill({ json: { unread: 0 } }));
  await page.route('**/api/network/conversations/unread', route => route.fulfill({ json: { conversations: 0 } }));
  await page.route('**/api/network/conversations/requests', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/conversations?*', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/messages/settings', route =>
    route.fulfill({ json: { readReceipts: true, typing: true, presence: true, requests: 'EVERYONE', version: 1 } })
  );
  await page.route('**/api/network/tags/trending', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/tags', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/suggestions', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/communities?*', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/events?*', route => route.fulfill({ json: { items: [], more: false } }));
  await page.route('**/api/network/feed/missions*', route => route.fulfill({ json: { posts: [], page: 0, more: false } }));
  await page.route('**/api/network/stream*', route => route.abort());
  await page.route('**/api/network/esn-scorecards*', route => route.fulfill({ json: { companies: [], threshold: 5, sharing: true } }));
  await page.route('**/api/network/activity', route =>
    route.fulfill({ json: { postsThisWeek: 0, reachedThisWeek: 0, followersLast30Days: 0, missionsPassed: 0, missionsTaken: 0 } })
  );
}

test.describe('Pass 20 extended end-to-end flows', () => {
  test('1. Admin Support Queue filters by kind & search, downloads attachment and confirms closing without reply', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    await page.route('**/api/users/capabilities', route =>
      route.fulfill({ json: { admin: true, features: { SOCIAL_NETWORK: true, OFFER_FEED: true, PUBLIC_PROFILES: true } } })
    );
    await page.route('**/api/admin/overview', route =>
      route.fulfill({ json: { accounts: 12, signupsLast30Days: 3, disabledAccounts: 0, featureWorkspaces: {} } })
    );
    await page.route('**/api/admin/help-feedback', route => route.fulfill({ json: [] }));
    await page.route('**/api/admin/ai-spend', route =>
      route.fulfill({ json: { month: '2027-01', totalRequests: 0, indezyKeyCostMicros: 0, ownKeyCostMicros: 0, byFeature: [] } })
    );
    await page.route('**/api/admin/offer-sites', route => route.fulfill({ json: { sites: [] } }));

    let downloaded = false;
    let closedVersion: string | null = null;
    await page.route('**/api/admin/support/requests', route =>
      route.fulfill({
        json: [
          {
            userId: 42,
            email: 'alice@example.com',
            request: {
              id: 501,
              kind: 'PROBLEM',
              subject: 'PDF invoice footer overlap',
              description: 'Footer overlaps line items on page 2.',
              status: 'OPEN',
              context: '/invoices',
              attachments: [
                { id: 901, requestId: 501, fileName: 'invoice-bug.pdf', contentType: 'application/pdf', sizeBytes: 12000 }
              ],
              messages: [],
              answer: null,
              createdAt: '2027-01-01T10:00:00Z',
              version: 4
            }
          },
          {
            userId: null,
            email: 'visitor@example.com',
            request: {
              id: 502,
              kind: 'QUESTION',
              subject: 'Pricing for teams',
              description: 'Do you support agencies?',
              status: 'OPEN',
              context: null,
              attachments: [],
              messages: [],
              answer: null,
              createdAt: '2027-01-01T09:00:00Z',
              version: 1
            }
          }
        ]
      })
    );
    await page.route('**/api/support/requests/501/attachments/901', route => {
      downloaded = true;
      return route.fulfill({ status: 200, contentType: 'application/pdf', body: Buffer.from('%PDF-1.4\n%%EOF') });
    });
    await page.route('**/api/admin/support/requests/501/close*', route => {
      closedVersion = new URL(route.request().url()).searchParams.get('version');
      return route.fulfill({
        json: {
          id: 501,
          kind: 'PROBLEM',
          subject: 'PDF invoice footer overlap',
          description: 'Footer overlaps line items on page 2.',
          status: 'CLOSED',
          context: '/invoices',
          attachments: [
            { id: 901, requestId: 501, fileName: 'invoice-bug.pdf', contentType: 'application/pdf', sizeBytes: 12000 }
          ],
          messages: [],
          answer: null,
          createdAt: '2027-01-01T10:00:00Z',
          version: 5
        }
      });
    });

    await page.goto('/admin');
    await page.getByRole('tab').last().click();
    await expect(page.locator('[data-admin-support="501"]')).toBeVisible();
    await expect(page.locator('[data-admin-support="502"]')).toBeVisible();

    await page.locator('[data-admin-support-kind]').click();
    await page.locator('mat-option', { hasText: 'A problem' }).click();
    await expect(page.locator('[data-admin-support="501"]')).toBeVisible();
    await expect(page.locator('[data-admin-support="502"]')).toHaveCount(0);

    await page.locator('[data-admin-support-search]').fill('overlap');
    await expect(page.locator('[data-admin-support="501"]')).toBeVisible();

    await page.locator('[data-admin-support-file="invoice-bug.pdf"]').click();
    await expect.poll(() => downloaded).toBe(true);

    await page.locator('[data-admin-support="501"] [data-admin-support-close-only]').click();
    await confirmDialog(page);
    await expect.poll(() => closedVersion).toBe('4');
    await expect(page.locator('[data-admin-support="501"] [data-admin-support-reopen]')).toBeVisible();
  });

  test('2. Project Detail AI Interview Debrief validates open interview step and copies thank-you note', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    await page.route('**/api/interview-steps/by-project/42/ordered', route =>
      route.fulfill({
        json: [
          { id: 701, projectId: 42, title: 'Technical Architecture Round', status: 'PLANNED', date: '2027-01-02T10:00:00', version: 3 }
        ]
      })
    );
    let updatedStatus: string | null = null;
    await page.route('**/api/interview-steps/701/status*', route => {
      updatedStatus = new URL(route.request().url()).searchParams.get('status');
      return route.fulfill({
        json: { id: 701, projectId: 42, title: 'Technical Architecture Round', status: updatedStatus ?? 'VALIDATED', version: 4 }
      });
    });
    await page.route('**/api/ai/interview/42/debrief*', route =>
      route.fulfill({
        json: {
          outcome: 'NEXT_ROUND',
          reason: null,
          nextRound: 'CTO Final Call',
          nextSteps: ['Send architecture diagram', 'Confirm start date'],
          thankYouSubject: 'Thank you for the technical discussion',
          thankYouBody: 'Thank you for your time today; looking forward to the CTO round.'
        }
      })
    );

    await page.goto('/projects/42');
    await page.locator('[data-ai-debrief-open]').click();
    await expect(page.locator('[data-ai-debrief-notes]')).toBeVisible();

    await page.locator('[data-ai-debrief-notes]').fill('Great technical session covering distributed tracing and Kubernetes.');
    await page.locator('[data-ai-debrief-read]').click();

    await expect(page.locator('[data-ai-debrief-outcome="NEXT_ROUND"]')).toBeVisible();
    await expect(page.locator('[data-ai-debrief-finish-step]')).toContainText('Technical Architecture Round');

    await page.locator('[data-ai-debrief-validate-step]').click();
    await expect.poll(() => updatedStatus).toBe('VALIDATED');
    await expect(page.locator('[data-ai-debrief-validate-step]')).toBeDisabled();

    await page.locator('[data-ai-debrief-copy]').click();
    await expect(page.locator('[data-ai-debrief-thanks]')).toContainText('looking forward to the CTO round');
  });

  test('3. Project Detail uploads attachment tagged with an active CV profile', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    await page.route('**/api/users/cv-profiles*', route =>
      route.fulfill({
        json: [
          { id: 88, name: 'Java Architect FR', language: 'FR', isDefault: true, archived: false, version: 1 }
        ]
      })
    );
    let uploadedCvProfileId: string | null = null;
    await page.route('**/api/projects/42/attachments*', route => {
      if (route.request().method() === 'POST') {
        uploadedCvProfileId = new URL(route.request().url()).searchParams.get('cvProfileId');
        return route.fulfill({
          json: {
            id: 401,
            fileName: 'tailored-java-cv.pdf',
            contentType: 'application/pdf',
            sizeBytes: 24500,
            inline: true,
            cvProfileId: 88,
            createdAt: '2027-01-02T10:00:00Z',
            version: 1
          }
        });
      }
      return route.fulfill({ json: [] });
    });

    await page.goto('/projects/42');
    const cvSelect = page.locator('[data-attachment-cv-profile]');
    await expect(cvSelect).toBeVisible();
    await cvSelect.focus();
    await page.keyboard.press('Enter');
    await page.locator('mat-option', { hasText: 'Java Architect FR' }).click();

    await page.locator('[data-attachments-dropzone] input[type="file"]').setInputFiles({
      name: 'tailored-java-cv.pdf',
      mimeType: 'application/pdf',
      buffer: Buffer.from('%PDF-1.4\n1 0 obj<<>>endobj\n%%EOF')
    });

    await expect.poll(() => uploadedCvProfileId).toBe('88');
    await expect(page.locator('[data-attachments-dropzone]')).toContainText('tailored-java-cv.pdf');
  });

  test('4. Project Email Dialog warns on template overwrite and sends with anonymous DOCX CV options', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    await page.route('**/api/contacts/emails/status', route =>
      route.fulfill({ json: { available: true, from: 'workspace@indezy.test', sentLast24Hours: 0, dailyLimit: 50 } })
    );
    await page.route('**/api/users/cv-profiles*', route =>
      route.fulfill({
        json: [
          { id: 91, name: 'Staff Architect EN', language: 'EN', isDefault: true, archived: false, version: 1 }
        ]
      })
    );
    await page.route('**/api/users/cv/info', route => route.fulfill({ status: 204, body: '' }));
    let sentPayload: Record<string, unknown> | null = null;
    await page.route('**/api/contacts/2/emails', route => {
      if (route.request().method() === 'POST') {
        sentPayload = route.request().postDataJSON() as Record<string, unknown>;
        return route.fulfill({ json: { id: 300, sentAt: '2027-01-02T10:00:00Z' } });
      }
      return route.fulfill({ json: [] });
    });

    await page.goto('/projects/42');
    await page.locator('app-project-email-button button').click();
    const dialog = page.locator('mat-dialog-container');
    await expect(dialog).toBeVisible();

    const bodyArea = dialog.locator('textarea[formcontrolname="body"]');
    await bodyArea.fill('Custom handcrafted email edits that must not be silently overwritten.');

    await dialog.locator('mat-select[formcontrolname="template"]').click();
    await page.locator('mat-option').nth(1).click();
    await expect(dialog.locator('[data-email-overwrite-warning]')).toBeVisible();
    await dialog.locator('[data-email-confirm-overwrite]').click();
    await expect(dialog.locator('[data-email-overwrite-warning]')).toHaveCount(0);
    await dialog.locator('input[formcontrolname="subject"]').fill('Rate proposal for Java developer');
    await bodyArea.fill('Please find attached my anonymized Word dossier.');

    await dialog.locator('[data-email-dossier] input[type="checkbox"]').check({ force: true });
    await expect(dialog.locator('[data-email-cv-options]')).toBeVisible();
    await dialog.locator('[data-email-cv]').click();
    await page.locator('mat-option', { hasText: 'Staff Architect EN' }).click();
    await dialog.locator('[data-email-cv-layout]').click();
    await page.locator('mat-option').nth(1).click();
    await dialog.locator('[data-email-cv-format]').click();
    await page.locator('mat-option').nth(1).click();

    await dialog.locator('[data-email-send]').click();
    await expect.poll(() => sentPayload).not.toBeNull();
    expect(sentPayload?.['cvProfileId']).toBe(91);
    expect(sentPayload?.['cvLayout']).toBe('ANONYMOUS');
    expect(sentPayload?.['cvFormat']).toBe('DOCX');
  });

  test('5. Project List bulk-assigns selected opportunities to a season via Project Selection Bar', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    await page.route('**/api/seasons/by-freelance/*', route =>
      route.fulfill({
        json: [
          { id: 7, name: 'Q1 2027 Sprint', active: true, startDate: '2027-01-01', endDate: '2027-03-31', version: 1 }
        ]
      })
    );
    let bulkBody: Record<string, unknown> | null = null;
    await page.route('**/api/projects/bulk', route => {
      bulkBody = route.request().postDataJSON() as Record<string, unknown>;
      return route.fulfill({ json: { updated: 2 } });
    });

    await page.goto('/projects');
    await expect(page.locator('[data-project-id="42"]')).toBeVisible();

    await page.locator('.results-summary mat-checkbox input[type="checkbox"]').check({ force: true });
    await expect(page.locator('[data-bulk-season]')).toBeVisible();

    await page.locator('[data-bulk-season]').click();
    await page.locator('.mat-mdc-menu-panel button', { hasText: 'Q1 2027 Sprint' }).click();

    await expect.poll(() => bulkBody).not.toBeNull();
    expect(bulkBody?.['action']).toBe('SEASON');
    expect(bulkBody?.['seasonId']).toBe(7);
    expect(bulkBody?.['projectIds']).toEqual([42, 43]);
  });

  test('6. Project Form creates a FORFAIT fixed-price opportunity with an inline contact', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let createdProject: Record<string, unknown> | null = null;
    let createdContact: Record<string, unknown> | null = null;
    await page.route('**/api/projects', route => {
      if (route.request().method() === 'POST') {
        createdProject = route.request().postDataJSON() as Record<string, unknown>;
        return route.fulfill({ json: { id: 99, ...createdProject, clientName: 'Acme Corp', version: 1 } });
      }
      return route.fallback();
    });
    await page.route('**/api/contacts', route => {
      if (route.request().method() === 'POST') {
        createdContact = route.request().postDataJSON() as Record<string, unknown>;
        return route.fulfill({ json: { id: 55, ...createdContact, version: 1 } });
      }
      return route.fallback();
    });

    await page.goto('/projects/new');
    await page.locator('input[formcontrolname="role"]').fill('Fixed-Price Cloud Audit');
    await page.locator('mat-select[formcontrolname="clientId"]').click();
    await page.locator('mat-option', { hasText: 'Acme' }).click();

    await page.locator('[data-pricing-kind]').click();
    await page.locator('mat-option').nth(1).click();
    await expect(page.locator('[data-fixed-budget]')).toBeVisible();
    await page.locator('[data-fixed-budget]').fill('18500');

    await page.locator('[data-toggle-inline-contact]').click();
    await expect(page.locator('[data-inline-contact-panel]')).toBeVisible();
    await page.locator('[data-inline-contact-first-name]').fill('Nadia');
    await page.locator('[data-inline-contact-panel] input[formcontrolname="lastName"]').fill('Moreau');
    await page.locator('[data-inline-contact-panel] input[formcontrolname="email"]').fill('nadia.moreau@acme.test');

    await page.locator('.form-actions button[color="primary"]').click();

    await expect.poll(() => createdProject).not.toBeNull();
    expect(createdProject?.['pricingKind']).toBe('FORFAIT');
    expect(createdProject?.['fixedBudget']).toBe(18500);
    await expect.poll(() => createdContact).not.toBeNull();
    expect(createdContact?.['firstName']).toBe('Nadia');
    expect(createdContact?.['email']).toBe('nadia.moreau@acme.test');
  });

  test('7. Network Search Results filters members and posts and follows a member from results', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    const memberQueries: string[] = [];
    const postQueries: string[] = [];
    let followedHandle: string | null = null;

    await page.route('**/api/network/search/members?*', route => {
      memberQueries.push(route.request().url());
      return route.fulfill({
        json: {
          members: [PEER_CARD],
          total: 1,
          page: 0,
          size: 20,
          followed: [],
          requested: [],
          privateCards: [],
          mutual: { claire_d: 2 }
        }
      });
    });
    await page.route('**/api/network/search/posts?*', route => {
      postQueries.push(route.request().url());
      return route.fulfill({
        json: {
          posts: [
            {
              id: 801,
              author: PEER_CARD,
              text: 'Kotlin Spring architecture notes',
              kind: 'POST',
              createdAt: '2027-01-01T10:00:00Z',
              likes: 4,
              liked: false,
              comments: 0,
              reposts: 0,
              reposted: false,
              saved: false,
              version: 1
            }
          ],
          page: 0,
          more: false
        }
      });
    });
    await page.route('**/api/network/tags/suggest*', route => route.fulfill({ json: ['kotlin'] }));
    await page.route('**/api/network/members/claire_d/follow', route => {
      if (route.request().method() === 'PUT') {
        followedHandle = 'claire_d';
        return route.fulfill({
          json: {
            card: PEER_CARD,
            following: true,
            requested: false,
            privateCard: false,
            followers: 1,
            follows: 0,
            own: false,
            muted: false,
            blocked: false
          }
        });
      }
      return route.fallback();
    });

    await page.goto('/network/search?q=kotlin&tab=members');
    await expect(page.locator('[data-search-result-member="claire_d"]')).toBeVisible();

    await page.locator('[data-filter-now]').click();
    await page.locator('[data-filter-remote]').click();
    await expect.poll(() => memberQueries.some(u => u.includes('now=true') && u.includes('remote=true'))).toBe(true);

    await page.locator('[data-search-follow="claire_d"]').click();
    await expect.poll(() => followedHandle).toBe('claire_d');

    await page.locator('[data-search-tab="posts"]').click();
    await expect(page.locator('[data-search-post-filters]')).toBeVisible();
    await page.locator('[data-filter-followed]').click();
    await expect.poll(() => postQueries.some(u => u.includes('followed=true'))).toBe(true);
  });

  test('8. Network Ideas filters by search query, status chip and sort order', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    const seenQueries: string[] = [];
    await page.route('**/api/network/ideas?*', route => {
      const url = route.request().url();
      seenQueries.push(url);
      const params = new URL(url).searchParams;
      const status = params.get('status');
      const items = [
        {
          id: 31,
          title: 'Multi-currency expense OCR',
          description: 'Detect USD and GBP automatically.',
          status: status || 'PLANNED',
          statusNote: 'Scheduled for Q2',
          votes: 18,
          voted: false,
          own: false,
          author: PEER_CARD,
          createdAt: '2027-01-01T08:00:00Z',
          version: 1
        }
      ];
      return route.fulfill({ json: { ideas: items, page: 0, more: false, administrator: false } });
    });

    await page.goto('/network/ideas');
    await expect(page.locator('[data-idea="31"]')).toBeVisible();

    await page.locator('[data-ideas-sort-new]').click();
    await expect.poll(() => seenQueries.some(u => u.includes('sort=NEW'))).toBe(true);

    await page.locator('[data-ideas-status="PLANNED"]').click();
    await expect.poll(() => seenQueries.some(u => u.includes('status=PLANNED'))).toBe(true);

    await page.locator('[data-ideas-filter]').fill('currency');
    await expect.poll(() => seenQueries.some(u => u.includes('q=currency'))).toBe(true);
    await expect(page.locator('[data-idea="31"]')).toContainText('Multi-currency expense OCR');
  });

  test('9. Public Market Report filters by skill search & region and exports CSV', async ({ page }) => {
    await page.route('**/api/public/market-report*', route =>
      route.fulfill({
        json: {
          quarter: '2026-Q4',
          from: '2026-10-01',
          to: '2026-12-31',
          offers: 240,
          threshold: 10,
          overall: { offers: 240, median: 620, low: 540, high: 710 },
          skills: [
            {
              skill: 'Java',
              figure: { offers: 95, median: 650, low: 580, high: 740 },
              previousMedian: 620,
              bySeniority: { JUNIOR: 450, CONFIRMED: 590, SENIOR: 670, EXPERT: 780 },
              byRegion: { '11': 690, '84': 610 }
            },
            {
              skill: 'Python',
              figure: { offers: 80, median: 610, low: 540, high: 690 },
              previousMedian: 600,
              bySeniority: { SENIOR: 640 },
              byRegion: { '11': 650 }
            }
          ],
          regions: [
            { regionCode: '11', name: 'Île-de-France', figure: { offers: 140, median: 670, low: 590, high: 760 } },
            { regionCode: '84', name: 'Auvergne-Rhône-Alpes', figure: { offers: 55, median: 590, low: 520, high: 660 } }
          ],
          quarters: ['2026-Q4', '2026-Q3']
        }
      })
    );

    await page.goto('/market-report');
    await expect(page.locator('[data-market-report-overall]')).toBeVisible();
    await expect(page.locator('[data-market-report-skill="Java"]')).toBeVisible();
    await expect(page.locator('[data-market-report-skill="Python"]')).toBeVisible();

    await page.locator('[data-market-report-skill-search]').fill('java');
    await expect(page.locator('[data-market-report-skill="Java"]')).toBeVisible();
    await expect(page.locator('[data-market-report-skill="Python"]')).toHaveCount(0);

    await page.locator('[data-market-report-region-filter]').click();
    await page.locator('mat-option', { hasText: 'Île-de-France' }).click();
    await expect(page.locator('[data-market-report-region-col]')).toContainText('Île-de-France');
    await expect(page.locator('[data-market-report-skill-region]')).toContainText('690');

    const downloadPromise = page.waitForEvent('download');
    await page.locator('[data-market-report-csv]').click();
    const download = await downloadPromise;
    expect(download.suggestedFilename()).toBe('indezy-market-report-2026-Q4.csv');
  });

  test('10. Opportunity Map filters pins by season, work mode, pricing kind, ESN & stage legend and clears filters', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    await page.route('https://tile.openstreetmap.org/**', route =>
      route.fulfill({ status: 200, contentType: 'image/png', body: Buffer.from('') })
    );
    await page.route('**/api/commute/map/*', route =>
      route.fulfill({
        json: {
          home: { label: 'Lyon', latitude: 45.764, longitude: 4.8357 },
          unplaced: 0,
          pins: [
            {
              projectId: 101,
              role: 'Java Architect',
              clientName: 'Acme Corp',
              middlemanName: 'BigESN',
              status: 'INTERVIEW',
              workMode: 'HYBRID',
              pricingKind: 'REGIE',
              seasonId: 7,
              seasonName: 'Q1 2027 Sprint',
              dailyRate: 680,
              place: 'Lyon Part-Dieu',
              latitude: 45.7604,
              longitude: 4.8594,
              drivingMinutes: 18,
              transitMinutes: 22
            },
            {
              projectId: 102,
              role: 'Fixed Audit',
              clientName: 'Beta Bank',
              middlemanName: null,
              status: 'OFFER',
              workMode: 'REMOTE',
              pricingKind: 'FORFAIT',
              seasonId: null,
              seasonName: null,
              dailyRate: null,
              place: 'Paris La Défense',
              latitude: 48.892,
              longitude: 2.238,
              drivingMinutes: null,
              transitMinutes: null
            }
          ]
        }
      })
    );

    await page.goto('/projects/map');
    await expect(page.locator('[data-map-filters]')).toBeVisible();
    await expect(page.locator('[data-map-summary]')).toContainText('2');

    await page.locator('[data-map-season]').click();
    await page.locator('mat-option', { hasText: 'Q1 2027 Sprint' }).click();
    await expect(page.locator('[data-map-summary]')).toContainText('1');

    await page.locator('[data-map-workmode]').click();
    await page.locator('mat-option').nth(2).click();
    await page.locator('[data-map-pricing]').click();
    await page.locator('mat-option').nth(1).click();
    await page.locator('[data-map-esn]').click();
    await page.locator('mat-option', { hasText: 'BigESN' }).click();
    await expect(page.locator('[data-map-summary]')).toContainText('1');

    await page.locator('[data-legend-stage="INTERVIEW"]').click();
    await expect(page.locator('[data-map-summary]')).toContainText('0');

    await page.locator('[data-map-clear-filters]').click();
    await expect(page.locator('[data-map-summary]')).toContainText('2');
  });

  test('11. Profile Personal Info inline-renames a skill in Skills Editor and saves profile', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let savedProfile: Record<string, unknown> | null = null;
    await page.route('**/api/users/profile', route => {
      if (route.request().method() === 'PUT') {
        savedProfile = route.request().postDataJSON() as Record<string, unknown>;
        return route.fulfill({ json: { ...savedProfile, version: 2 } });
      }
      return route.fulfill({
        json: {
          firstName: 'Workspace',
          lastName: 'Test',
          email: 'workspace@indezy.test',
          skills: ['Java', 'Angular'],
          skillDetails: [{ name: 'Java', level: 'EXPERT', years: 10 }],
          version: 1
        }
      });
    });

    await page.goto('/profile');
    await expect(page.locator('.skill-name', { hasText: 'Java' })).toBeVisible();

    await page.locator('.skill-row', { hasText: 'Java' }).locator('[data-edit-skill]').click();
    const renameInput = page.locator('[data-inline-rename-input]');
    await expect(renameInput).toBeVisible();
    await renameInput.fill('Java 25');
    await page.locator('[data-save-inline-rename]').click();

    await expect(page.locator('.skill-name', { hasText: 'Java 25' })).toBeVisible();
    await page.locator('button[type="submit"]').first().click();

    await expect.poll(() => savedProfile).not.toBeNull();
    expect(savedProfile?.['skills']).toContain('Java 25');
  });

  test('12. Profile Posting Dossier Dialog extracts brief from PDF and rewords kept Word CV (DOCX)', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    await page.route('**/api/users/cv/info', route =>
      route.fulfill({ json: { fileName: 'architect-cv.docx', keptAt: '2027-01-01T09:00:00Z' } })
    );
    await page.route('**/api/cv-profiles*', route => route.fulfill({ json: [] }));
    await page.route('**/api/ai/posting/pdf', route =>
      route.fulfill({ json: { text: 'Senior Cloud Platform Architect needed for Kubernetes migration.', cut: false } })
    );
    let reviewedPosting: Record<string, unknown> | null = null;
    await page.route('**/api/ai/kept-cv/posting/review', route => {
      reviewedPosting = route.request().postDataJSON() as Record<string, unknown>;
      return route.fulfill({
        json: {
          fileName: 'architect-cv.docx',
          cut: false,
          changes: [
            {
              number: 1,
              before: 'Designed Java backends for financial clients.',
              after: 'Designed cloud-native Kubernetes platforms and Java backends for financial clients.'
            }
          ]
        }
      });
    });
    let downloadedDocx = false;
    await page.route('**/api/ai/kept-cv/docx', route => {
      downloadedDocx = true;
      return route.fulfill({
        status: 200,
        contentType: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
        body: Buffer.from('PK\x03\x04mock-docx')
      });
    });

    await page.goto('/profile');
    await page.locator('[data-dossier="profile"]').click();
    await page.locator('[data-dossier-posting]').click();

    await expect(page.locator('[data-posting-dossier-text]')).toBeVisible();
    await page.locator('[data-posting-dossier-pdf-input]').setInputFiles({
      name: 'mission-brief.pdf',
      mimeType: 'application/pdf',
      buffer: Buffer.from('%PDF-1.4\n1 0 obj<<>>endobj\n%%EOF')
    });
    await expect(page.locator('[data-posting-dossier-text]')).toHaveValue(/Kubernetes migration/);

    await expect(page.locator('[data-posting-dossier-kept-word]')).toBeVisible();
    await page.locator('[data-posting-dossier-kept-word]').click();

    await expect.poll(() => reviewedPosting).not.toBeNull();
    expect(String(reviewedPosting?.['text'] ?? '')).toContain('Kubernetes migration');
    await expect(page.locator('[data-kept-cv-paragraph="1"]')).toBeVisible();

    await page.locator('[data-kept-cv-download]').click();
    await expect.poll(() => downloadedDocx).toBe(true);
  });
});
