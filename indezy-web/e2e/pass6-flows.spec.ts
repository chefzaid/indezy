import { expect, test } from './fixtures';
import { mockWorkspaceSession } from './helpers/workspace';
import { mockWorkspaceData } from './helpers/workspace-data';

test.describe('Pass 6 extended end-to-end flows', () => {
  test('Contract Analysis AI dialog uploads PDF, renders risk findings, and applies selected items', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    await page.route('**/api/projects/42', route => route.fulfill({
      json: {
        id: 42, role: 'Java developer', status: 'WON', clientId: 3, clientName: 'Acme',
        dailyRate: 650, workMode: 'HYBRID', techStack: 'Java, Spring Boot', version: 1,
        contractChecks: []
      }
    }));

    let applyBody: Record<string, unknown> | null = null;
    await page.route('**/api/projects/42/contract-analysis', async route => {
      await route.fulfill({
        json: {
          fileName: 'msa-acme.pdf',
          aiPowered: true,
          purchaseOrder: { number: 'PO-2026-88', dayCeiling: 120, amountCeiling: 84000, paymentTermDays: 75 },
          nonSolicitationMonths: 18,
          missionEndDate: '2026-12-31',
          findings: [
            { point: 'PAYMENT_TERMS', severity: 'RISK', title: '75-day payment term', explanation: 'Exceeds LME 60-day cap.', quote: 'Payment due at 75 days.' },
            { point: 'INTELLECTUAL_PROPERTY', severity: 'OK', title: 'Standard IP clause', explanation: 'Transfers deliverables upon payment.', quote: null }
          ],
          summary: '1 legal risk detected on payment terms.'
        }
      });
    });
    await page.route('**/api/projects/42/contract-analysis/apply', async route => {
      applyBody = route.request().postDataJSON() as Record<string, unknown>;
      await route.fulfill({ json: { project: { id: 42, nonSolicitationMonths: 18, version: 2 }, checks: [], purchaseOrder: null } });
    });

    await page.goto('/projects/42');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-contract-analyze-btn]')).toBeVisible();
    await page.locator('[data-contract-analyze-btn]').click();
    await expect(page.locator('[data-contract-analysis-dialog]')).toBeVisible();

    await page.locator('[data-contract-file-input]').setInputFiles({
      name: 'msa-acme.pdf',
      mimeType: 'application/pdf',
      buffer: Buffer.from('%PDF-1.4\n%fake-contract\n%%EOF')
    });
    await expect(page.locator('[data-contract-findings]')).toBeVisible();
    await expect(page.locator('[data-contract-findings]')).toContainText('75-day payment term');

    await page.locator('[data-contract-apply]').click();
    await expect(page.locator('[data-contract-analysis-dialog]')).toHaveCount(0);
    expect(applyBody).not.toBeNull();
    expect(applyBody!['applyPurchaseOrder']).toBe(true);
    expect(applyBody!['applyNonSolicitation']).toBe(true);
  });

  test('Opportunity Comparator compares selected projects and Offer page displays ESN Cluster Radar with doublon alert', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    await page.route('**/api/projects/43', route => route.fulfill({
      json: {
        id: 43, role: 'Data engineer', status: 'CONTACT', clientId: 3, clientName: 'Acme',
        dailyRate: 720, workMode: 'REMOTE', techStack: 'Python, Spark', version: 0
      }
    }));

    await page.goto('/projects');
    await page.waitForLoadState('networkidle');
    const checkboxes = page.locator('mat-checkbox.select-project input[type="checkbox"]');
    await expect(checkboxes.nth(1)).toBeVisible();
    await checkboxes.nth(0).click({ force: true });
    await checkboxes.nth(1).click({ force: true });

    await expect(page.locator('[data-compare-opportunities]')).toBeVisible();
    await page.locator('[data-compare-opportunities]').click();
    await expect(page.locator('app-opportunity-compare-dialog')).toBeVisible();
    await expect(page.locator('app-opportunity-compare-dialog')).toContainText('Java developer');
    await expect(page.locator('app-opportunity-compare-dialog')).toContainText('Data engineer');

    // Offer Cluster ESN Radar + doublon pipeline alert on /offers/55
    await page.route('**/api/offers/55', route => route.fulfill({
      json: {
        id: 55, title: 'Senior Java / Kafka Freelance', company: 'ESN Alpha', city: 'Paris',
        dailyRateMin: 680, dailyRateMax: 740, remoteMode: 'HYBRID', skills: ['Java', 'Kafka'],
        sourceSite: 'FREEWORK', externalUrl: 'https://free-work.com/55', publishedAt: '2026-12-28T09:00:00',
        clusterSummary: { offerCount: 2, publisherCount: 2, minDailyRate: 640, maxDailyRate: 740 },
        clusterKey: 'ck-java-paris'
      }
    }));
    await page.route('**/api/offers/55/cluster', route => route.fulfill({
      json: {
        clusterKey: 'ck-java-paris',
        offerCount: 2,
        publisherCount: 2,
        minDailyRate: 640,
        maxDailyRate: 740,
        alreadyInPipelineCompany: 'ESN Beta',
        alreadyInPipelineProjectId: 1,
        siblings: [
          { id: 55, company: 'ESN Alpha', dailyRateMin: 680, dailyRateMax: 740, remoteMode: 'HYBRID', publishedAt: '2026-12-28T09:00:00', sourceSite: 'FREEWORK' },
          { id: 56, company: 'ESN Beta', dailyRateMin: 640, dailyRateMax: 680, remoteMode: 'HYBRID', publishedAt: '2026-12-27T09:00:00', sourceSite: 'COLLECTIVE' }
        ]
      }
    }));

    await page.goto('/offers/55');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-offer-cluster-panel]')).toBeVisible();
    await expect(page.locator('[data-offer-page-doublon]')).toContainText('ESN Beta');
    await expect(page.locator('[data-offer-cluster-panel]')).toContainText('ESN Alpha');
  });

  test('Skill ROI Analytics card renders baseline and adjacent skill TJM lifts on /review', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    await page.route('**/api/analytics/skill-roi*', route => route.fulfill({
      json: {
        baselineOffers: 142,
        baselineMedianTjm: 680,
        minSampleThreshold: 5,
        topAdjacentSkills: [
          { skill: 'Kubernetes', sampleCount: 38, medianTjm: 775, medianDeltaEur: 95 },
          { skill: 'Terraform', sampleCount: 21, medianTjm: 750, medianDeltaEur: 70 }
        ]
      }
    }));

    await page.goto('/review');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-skill-roi-card]')).toBeVisible();
    await expect(page.locator('[data-skill-roi-card]')).toContainText('Kubernetes');
    await expect(page.locator('[data-skill-roi-card]')).toContainText('+95');
    await expect(page.locator('[data-skill-roi-card]')).toContainText('Terraform');
  });

  test('Interactive public token pages handle /verify-email, /book/cancel/:token, and /emails/unsubscribe/weekly-digest', async ({ page }) => {
    await page.route('**/api/users/capabilities', route => route.fulfill({ json: { admin: false, features: {} } }));

    // 1. /verify-email#<token>
    let verifyToken: string | null = null;
    await page.route('**/api/auth/verify-email', async route => {
      verifyToken = (route.request().postDataJSON() as { token: string }).token;
      await route.fulfill({ json: { token: '', user: null } });
    });
    await page.goto('/verify-email#verify-tok-123');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-verify-confirm]')).toBeVisible();
    await page.locator('[data-verify-confirm]').click();
    await expect.poll(() => verifyToken).toBe('verify-tok-123');

    // 2. /book/cancel/:token
    let bookingCancelled = false;
    await page.route('**/api/public/booking/cancel/cancel-tok-99', async route => {
      bookingCancelled = true;
      await route.fulfill({
        json: { startsAt: '2026-12-31T10:00:00Z', endsAt: '2026-12-31T10:30:00Z', freelancer: 'Alice Martin' }
      });
    });
    await page.goto('/book/cancel/cancel-tok-99');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-book-confirm-cancel]')).toBeVisible();
    await page.locator('[data-book-confirm-cancel]').click();
    await expect(page.locator('[data-book-cancelled]')).toBeVisible();
    expect(bookingCancelled).toBe(true);

    // 3. /emails/unsubscribe/weekly-digest#<token>
    let unsubscribed = false;
    await page.route('**/api/public/weekly-digest/status', route => route.fulfill({ json: { subscribed: true } }));
    await page.route('**/api/public/weekly-digest/unsubscribe', async route => {
      unsubscribed = true;
      await route.fulfill({ json: { subscribed: false } });
    });
    await page.goto('/emails/unsubscribe/weekly-digest#digest-tok-7');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-unsubscribe]')).toBeVisible();
    await page.locator('[data-unsubscribe]').click();
    await expect(page.locator('[data-unsubscribed]')).toBeVisible();
    expect(unsubscribed).toBe(true);
  });

  test('Compliance vault replaces a document file in place and public pack page downloads ZIP archive', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const docs = [
      {
        id: 11, type: 'URSSAF_VIGILANCE', label: 'URSSAF Q4', fileName: 'urssaf-old.pdf',
        contentType: 'application/pdf', sizeBytes: 12000, issuedOn: '2026-06-01', expiresOn: '2026-12-01',
        validity: 'EXPIRED', version: 2
      }
    ];
    let replaced = false;
    await page.route('**/api/compliance-documents', route => route.fulfill({ json: docs }));
    await page.route('**/api/compliance-packs', route => route.fulfill({ json: [] }));
    await page.route('**/api/compliance-documents/11/file', async route => {
      replaced = true;
      docs[0] = { ...docs[0], fileName: 'urssaf-new.pdf', validity: 'VALID', expiresOn: '2027-06-01', version: 3 };
      await route.fulfill({ json: docs[0] });
    });

    await page.goto('/documents');
    await page.waitForLoadState('networkidle');
    await page.locator('[data-document="11"] button[aria-haspopup="menu"]').click();
    await page.locator('[data-replace-file]').click();
    await page.locator('[data-document-file]').setInputFiles({
      name: 'urssaf-new.pdf',
      mimeType: 'application/pdf',
      buffer: Buffer.from('%PDF-1.4\n%new-urssaf\n%%EOF')
    });
    await page.locator('[data-save-document]').click();
    await expect.poll(() => replaced).toBe(true);
    await expect(page.locator('[data-document="11"]')).toContainText('urssaf-new.pdf');

    // Public Compliance Pack ZIP download
    let zipRequested = false;
    await page.route('**/api/public/compliance-packs', route => route.fulfill({
      json: {
        sharedBy: 'Alice Martin', recipient: 'ESN Alpha', expiresAt: '2027-01-31T23:59:59Z',
        documents: [
          { id: 11, type: 'URSSAF_VIGILANCE', label: 'URSSAF', fileName: 'urssaf-new.pdf', sizeBytes: 12000, expiresOn: '2027-06-01', validity: 'VALID' },
          { id: 12, type: 'BANK_DETAILS', label: 'RIB', fileName: 'rib.pdf', sizeBytes: 8000, expiresOn: null, validity: 'NO_EXPIRY' }
        ]
      }
    }));
    await page.route('**/api/public/compliance-packs/zip', async route => {
      zipRequested = true;
      await route.fulfill({ status: 200, contentType: 'application/zip', body: Buffer.from('PK\x03\x04mockzip') });
    });

    await page.goto('/documents-pack#pack-tok-42');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-download-zip]')).toBeVisible();
    await page.locator('[data-download-zip]').click();
    await expect.poll(() => zipRequested).toBe(true);
  });

  test('Quotes support validity extend and direct email; Invoices support direct email', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let quoteExtended = false;
    let quoteEmailed = false;
    let invoiceEmailed = false;

    const quote = {
      id: 10, number: 'D2026-0010', status: 'SENT', expired: true, clientId: 3, clientName: 'Acme',
      projectId: 42, projectRole: 'Lead Java', issueDate: '2026-10-01', validUntil: '2026-11-01', validityDays: 30,
      language: 'EN', currency: 'EUR', lines: [{ description: 'Consulting', quantity: 10, unitPrice: 700, vatRate: 20 }],
      excludingVat: 7000, vat: 1400, total: 8400, version: 1
    };
    const invoice = {
      id: 20, kind: 'INVOICE', number: 'F2026-0020', status: 'ISSUED', overdue: false, clientId: 3, clientName: 'Acme',
      projectId: 42, projectRole: 'Lead Java', issueDate: '2026-12-01', dueDate: '2026-12-31',
      language: 'EN', currency: 'EUR', lines: [{ description: 'Consulting', quantity: 10, unitPrice: 700, vatRate: 20 }],
      excludingVat: 7000, vat: 1400, total: 8400, version: 1
    };

    await page.route('**/api/contacts/emails/status', route => route.fulfill({
      json: { available: true, enabled: true, dailyMax: 50, sentToday: 2, replyTracking: false }
    }));
    await page.route('**/api/contacts/by-client/3', route => route.fulfill({
      json: [{ id: 2, firstName: 'Alice', lastName: 'Martin', email: 'alice@acme.example', clientId: 3, clientName: 'Acme' }]
    }));
    await page.route('**/api/quotes', route => route.fulfill({ json: [quote] }));
    await page.route('**/api/quotes/10/extend*', async route => {
      quoteExtended = true;
      quote.expired = false;
      quote.validUntil = '2027-01-30';
      await route.fulfill({ json: quote });
    });
    await page.route('**/api/quotes/10/email', async route => {
      quoteEmailed = true;
      await route.fulfill({ status: 204 });
    });
    await page.route('**/api/invoices/by-freelance/*', route => route.fulfill({ json: [invoice] }));
    await page.route('**/api/invoices/20/email', async route => {
      invoiceEmailed = true;
      await route.fulfill({ status: 204 });
    });

    await page.goto('/quotes');
    await page.waitForLoadState('networkidle');
    await page.locator('[data-quote="10"] button[aria-haspopup="menu"]').click();
    await page.locator('[data-extend-quote]').click();
    await expect.poll(() => quoteExtended).toBe(true);

    await page.locator('[data-quote="10"] button[aria-haspopup="menu"]').click();
    await page.locator('[data-email-quote]').click();
    await expect(page.locator('[data-client-email-send]')).toBeVisible();
    await page.locator('[data-client-email-send]').click();
    await expect.poll(() => quoteEmailed).toBe(true);

    await page.goto('/invoices');
    await page.waitForLoadState('networkidle');
    await page.locator('[data-invoice="20"] button[aria-haspopup="menu"]').click();
    await page.locator('[data-invoice-send-email]').click();
    await expect(page.locator('[data-client-email-send]')).toBeVisible();
    await page.locator('[data-client-email-send]').click();
    await expect.poll(() => invoiceEmailed).toBe(true);
  });

  test('Client reviews v2 supports helpful votes, AI polish, and Interview track submission', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await page.route('**/api/users/capabilities', route => route.fulfill({ json: { admin: false, features: { SOCIAL_NETWORK: true } } }));

    let helpfulVoted = false;
    let polished = false;
    let submittedTrack: string | null = null;

    const reviewsPayload = {
      companyKey: 'siren:552100554',
      companyName: 'Acme Corp',
      kind: 'CLIENT',
      count: 1,
      missionCount: 0,
      interviewCount: 1,
      canReview: false,
      canReviewInterview: true,
      mine: null,
      mineInterview: null,
      interviewAverages: { processSpeed: 4, communication: 5, rateTransparency: 4, technicalRelevance: 5, tagCounts: { FAST_AND_RESPECTFUL: 1 } },
      reviews: [
        {
          id: 501, track: 'INTERVIEW', mine: false, status: 'PUBLISHED', processRating: 4, communicationRating: 5,
          rateRating: 4, technicalRelevanceRating: 5, processTags: ['FAST_AND_RESPECTFUL'],
          text: 'Clear technical screen and transparent budget.', helpfulCount: 2, helpfulVotedByMe: false,
          updatedAt: '2026-12-20T10:00:00'
        }
      ]
    };

    await page.route('**/api/network/reviews/client/3', async route => {
      if (route.request().method() === 'PUT') {
        const body = route.request().postDataJSON() as { track?: string; text: string };
        submittedTrack = body.track ?? null;
        await route.fulfill({
          json: {
            ...reviewsPayload,
            count: 2,
            interviewCount: 2,
            mineInterview: { id: 502, track: 'INTERVIEW', mine: true, status: 'PUBLISHED', text: body.text }
          }
        });
      } else {
        await route.fulfill({ json: reviewsPayload });
      }
    });
    await page.route('**/api/network/reviews/501/helpful', async route => {
      helpfulVoted = true;
      await route.fulfill({ json: { helpfulCount: 3, helpfulVotedByMe: true } });
    });
    await page.route('**/api/network/reviews/client/3/polish', async route => {
      polished = true;
      await route.fulfill({
        json: {
          aiGenerated: true, detectedReasons: [],
          text: 'Well-structured technical interview with clear daily rate expectations.',
          pros: 'Fast feedback', cons: null, advice: null
        }
      });
    });

    await page.goto('/clients/3');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-helpful-review]')).toBeVisible();
    await page.locator('[data-helpful-review]').click();
    await expect.poll(() => helpfulVoted).toBe(true);
    await expect(page.locator('[data-helpful-review]')).toContainText('(3)');

    await page.locator('[data-write-interview-review]').click();
    await page.locator('[data-rating="processRating"] mat-button-toggle').nth(3).click();
    await page.locator('[data-rating="communicationRating"] mat-button-toggle').nth(4).click();
    await page.locator('[data-rating="rateRating"] mat-button-toggle').nth(3).click();
    await page.locator('[data-rating="technicalRelevanceRating"] mat-button-toggle').nth(4).click();
    await page.locator('[data-process-tag="FAST_AND_RESPECTFUL"]').click();
    await page.locator('[data-review-text]').fill('Good interview process with fast feedback from the lead.');

    await page.locator('[data-polish-review]').click();
    await expect.poll(() => polished).toBe(true);
    await expect(page.locator('[data-review-text]')).toHaveValue('Well-structured technical interview with clear daily rate expectations.');

    await page.locator('[data-save-review]').click();
    await expect.poll(() => submittedTrack).toBe('INTERVIEW');
  });

  test('Profile webhooks rotate secret & retry failed delivery, and Sources page merges duplicate sources', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let rotated = false;
    let retried = false;
    const webhook = {
      id: 7, url: 'https://hooks.example.test/indezy', events: ['INVOICE_PAID'],
      active: true, consecutiveFailures: 1, lastSuccessAt: null, lastFailureAt: '2026-12-29T10:00:00', version: 1
    };
    const delivery = {
      id: 91, event: 'INVOICE_PAID', status: 'FAILED', responseStatus: 502,
      attempts: 1, createdAt: '2026-12-29T10:00:00', lastAttemptAt: '2026-12-29T10:01:00'
    };

    await page.route('**/api/users/webhooks', route => route.fulfill({ json: [webhook] }));
    await page.route('**/api/users/webhooks/7/rotate-secret*', async route => {
      rotated = true;
      await route.fulfill({ json: { webhook: { ...webhook, version: 2 }, secret: 'whsec_rotated_64chars_example' } });
    });
    await page.route('**/api/users/webhooks/7/deliveries', route => route.fulfill({ json: [delivery] }));
    await page.route('**/api/users/webhooks/7/deliveries/91/retry', async route => {
      retried = true;
      await route.fulfill({ status: 202, json: { ...delivery, status: 'PENDING' } });
    });

    await page.goto('/profile?tab=security');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-webhook="7"]')).toBeVisible();
    await page.locator('[data-webhook="7"] [data-rotate-webhook]').click();
    await page.locator('mat-dialog-container mat-dialog-actions button').last().click();
    await expect.poll(() => rotated).toBe(true);
    await expect(page.locator('[data-webhook-secret]')).toContainText('whsec_rotated_64chars_example');

    await page.locator('[data-webhook="7"] [data-show-deliveries]').click();
    await expect(page.locator('[data-retry-delivery="91"]')).toBeVisible();
    await page.locator('[data-retry-delivery="91"]').click();
    await expect.poll(() => retried).toBe(true);

    // Sources merge
    let mergedTarget: number | null = null;
    await page.route('**/api/sources/by-freelance/*', route => route.fulfill({
      json: [
        { id: 1, name: 'Free-Work', type: 'JOB_BOARD', popularityRating: 4, usefulnessRating: 4, totalProjects: 3 },
        { id: 2, name: 'FreeWork', type: 'JOB_BOARD', popularityRating: 4, usefulnessRating: 5, totalProjects: 5 }
      ]
    }));
    await page.route('**/api/sources/1/merge', async route => {
      mergedTarget = (route.request().postDataJSON() as { targetId: number }).targetId;
      await route.fulfill({ json: { id: 2, name: 'FreeWork', type: 'JOB_BOARD', popularityRating: 4, usefulnessRating: 5, totalProjects: 8 } });
    });

    await page.goto('/sources');
    await page.waitForLoadState('networkidle');
    await page.locator('[data-source-merge]').first().click();
    await page.locator('.cdk-overlay-container [mat-menu-item]').first().click();
    await page.locator('mat-dialog-container mat-dialog-actions button').last().click();
    await expect.poll(() => mergedTarget).toBe(2);
  });
});
