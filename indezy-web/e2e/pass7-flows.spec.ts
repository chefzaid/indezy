import { expect, test } from './fixtures';
import { mockWorkspaceSession } from './helpers/workspace';
import { mockWorkspaceData } from './helpers/workspace-data';

test.describe('Pass 7 extended end-to-end flows', () => {
  test('Admin console renders AI spend and scraper health, executes account security actions, and lifts moderation sanctions', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    await page.route('**/api/users/capabilities', route => route.fulfill({
      json: {
        admin: true,
        features: { SOCIAL_NETWORK: true, PUBLIC_PROFILES: true, DATA_IMPORT: true, AI: true }
      }
    }));
    await page.route('**/api/admin/overview', route => route.fulfill({
      json: { accounts: 120, signupsLast30Days: 14, disabledAccounts: 2, featureWorkspaces: { INVOICES: 80, SIMULATORS: 55 } }
    }));
    await page.route('**/api/admin/help-feedback', route => route.fulfill({ json: [] }));
    await page.route('**/api/admin/ai-spend*', route => route.fulfill({
      json: {
        month: '2026-12',
        totalRequests: 42,
        indezyKeyCostMicros: 1_250_000,
        ownKeyCostMicros: 500_000,
        byFeature: [{ feature: 'TRIAGE', requests: 25, costMicros: 750_000 }]
      }
    }));
    await page.route('**/api/admin/offer-sites', route => route.fulfill({
      json: {
        sites: [{ site: 'FREEWORK', name: 'Free-Work', status: 'OK', openOffers: 312, lastSuccessAt: '2026-12-30T08:00:00Z' }],
        leftOut: [],
        refreshEnabled: true
      }
    }));

    const statusesSeen: string[] = [];
    let signedOut = false;
    let reset2fa = false;
    let resentVerification = false;
    const account = {
      id: 22, firstName: 'Bob', lastName: 'Martin', email: 'bob@example.test',
      createdAt: '2026-11-01T09:00:00Z', lastLoginAt: '2026-12-29T10:00:00Z',
      admin: false, deleted: false, disabledAt: null, twoFactorEnabled: true, emailVerified: false
    };
    await page.route('**/api/admin/accounts?*', route => {
      const url = new URL(route.request().url());
      statusesSeen.push(url.searchParams.get('status') ?? 'all');
      return route.fulfill({ json: { accounts: [account], total: 1, page: 0, size: 20 } });
    });
    await page.route('**/api/admin/accounts/22/sign-out', route => {
      signedOut = true;
      return route.fulfill({ json: account });
    });
    await page.route('**/api/admin/accounts/22/reset-2fa', route => {
      reset2fa = true;
      account.twoFactorEnabled = false;
      return route.fulfill({ json: account });
    });
    await page.route('**/api/admin/accounts/22/resend-verification', route => {
      resentVerification = true;
      return route.fulfill({ status: 204, body: '' });
    });

    let liftedSanction = false;
    await page.route('**/api/admin/network/reports/dashboard*', route => route.fulfill({
      json: { days: 90, total: 0, open: 0, openUnderADay: 0, openUnderAWeek: 0, openOlder: 0, byReason: {}, byTarget: {}, companies: [] }
    }));
    await page.route('**/api/admin/network/reports', route => route.fulfill({
      json: { openCount: 0, open: [], held: [], heldReviews: [], resolved: [] }
    }));
    await page.route('**/api/admin/network/sanctioned', route => route.fulfill({
      json: [{ accountId: 33, handle: 'spammer', name: 'Spam Bot', banned: true, bannedAt: '2026-12-15T12:00:00Z', suspendedUntil: null }]
    }));
    await page.route('**/api/admin/network/sanctioned/33*', route => {
      liftedSanction = true;
      return route.fulfill({ json: [] });
    });

    await page.goto('/admin');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-admin-ai-spend]')).toBeVisible();
    await expect(page.locator('[data-admin-ai-spend]')).toContainText('Offer feed triage');
    await expect(page.locator('[data-admin-offer-sites]')).toBeVisible();
    await expect(page.locator('[data-admin-offer-sites]')).toContainText('Free-Work');

    // Switch to Accounts tab
    await page.getByRole('tab', { name: /Accounts/i }).click();
    await expect(page.locator('[data-account="22"]')).toBeVisible();
    await page.locator('[data-admin-status-filter] mat-button-toggle').nth(4).click();
    await expect.poll(() => statusesSeen.includes('unverified')).toBe(true);

    // Force sign-out (confirmed)
    await page.locator('[data-account-menu="22"]').click();
    await page.locator('[data-account-sign-out]').click();
    await page.locator('app-confirm-dialog button[color="warn"], mat-dialog-container button[mat-flat-button]').last().click();
    await expect.poll(() => signedOut).toBe(true);

    // Reset 2FA (confirmed)
    await page.locator('[data-account-menu="22"]').click();
    await page.locator('[data-account-reset-2fa]').click();
    await page.locator('app-confirm-dialog button[color="warn"], mat-dialog-container button[mat-flat-button]').last().click();
    await expect.poll(() => reset2fa).toBe(true);

    // Resend verification email
    await page.locator('[data-account-menu="22"]').click();
    await page.locator('[data-account-resend-verification]').click();
    await expect.poll(() => resentVerification).toBe(true);

    // Switch to Moderation tab and lift sanction
    await page.getByRole('tab', { name: /Moderation/i }).click();
    await expect(page.locator('[data-sanctioned="33"]')).toBeVisible();
    await page.locator('[data-lift-sanction="33"]').click();
    await page.locator('mat-dialog-container mat-dialog-actions button').last().click();
    await expect.poll(() => liftedSanction).toBe(true);
    await expect(page.locator('[data-sanctioned="33"]')).toHaveCount(0);
  });

  test('Public TJM Calculator computes forward comparison in FR and reverse TJM in EN', async ({ page }) => {
    await page.route('**/api/users/capabilities', route => route.fulfill({ json: { admin: false, features: {} } }));

    const payloads: Array<{ tjm: number; targetNetMonthly: number | null }> = [];
    await page.route('**/api/public/calculators/tjm', async route => {
      const body = route.request().postDataJSON() as { tjm: number; billedDays: number; targetNetMonthly: number | null };
      payloads.push({ tjm: body.tjm, targetNetMonthly: body.targetNetMonthly });
      const annual = body.tjm * body.billedDays;
      await route.fulfill({
        json: {
          taxYear: 2026,
          comparison: {
            taxYear: 2026,
            bestByCash: 'MICRO_BNC',
            bestByWealth: 'EURL_IS',
            results: [
              {
                status: 'MICRO_BNC', taxYear: 2026, annualRevenueHt: annual, operatingExpenses: 7200,
                socialContributions: 25000, corporateTax: 0, incomeTax: 12000, flatTaxAndPs: 0, pumaTax: 0,
                netImmediateCashAnnual: Math.round(annual * 0.65), netImmediateCashMonthly: Math.round(annual * 0.65 / 12),
                taxFreePerksAnnual: 0, retirementAndSavingsAnnual: 0, retainedCompanyCashAnnual: 0,
                totalNetWealthAnnual: Math.round(annual * 0.65), effectiveRetentionPercent: 65.0,
                cdiEquivalentGrossAnnual: annual, salaryGross: 0, salaryNetBeforeIr: 0, dividendsGross: 0, dividendsNet: 0,
                socialProtection: { retirementQuarters: 4, estimatedAnnualPensionPoints: 80, unemploymentCovered: false, dailyAllowancesCovered: true, pumaTriggered: false, pumaAmount: 0 },
                formulaTrail: [], alerts: [], optimizationDeltas: []
              }
            ]
          },
          reverse: body.targetNetMonthly ? {
            targetNetMonthly: body.targetNetMonthly,
            billedDays: body.billedDays,
            byStatus: [
              { status: 'MICRO_BNC', requiredTjm: 520, requiredAnnualCaHt: 109200, effectiveRetentionPercent: 64.5 },
              { status: 'SASU_IS', requiredTjm: 615, requiredAnnualCaHt: 129150, effectiveRetentionPercent: 56.8 }
            ]
          } : null
        }
      });
    });

    await page.goto('/calculateur-tjm');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-tjm-comparison-table]')).toBeVisible();
    await page.locator('input[name="tjm"]').fill('750');
    await page.locator('[data-run-tjm-calc]').click();
    await expect.poll(() => payloads.some(p => p.tjm === 750)).toBe(true);

    await page.goto('/en/tjm-calculator');
    await page.waitForLoadState('networkidle');
    await page.locator('mat-button-toggle[value="reverse"] button').click();
    await expect(page.locator('[data-tjm-reverse-table]')).toBeVisible();
    await expect(page.locator('[data-tjm-reverse-table]')).toContainText('615');
    expect(payloads.some(p => p.targetNetMonthly === 5000)).toBe(true);
  });

  test('Profile supports 2FA disable, test digest, web push device revocation and test push, and unsubscribe-all', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let twoFaDisabled = false;
    let testDigestSent = false;
    let unsubscribedAll = false;
    let testPushSent = false;
    let deviceRevoked = false;

    await page.route('**/api/users/security', route => route.fulfill({ json: { twoFactorEnabled: true } }));
    await page.route('**/api/users/security/2fa/disable', route => {
      twoFaDisabled = true;
      return route.fulfill({ json: true });
    });
    await page.route('**/api/users/notifications', route => route.fulfill({
      json: { weeklyReports: true, weeklyDigestSections: ['PIPELINE'], bookingEmails: true, newOffersBadge: true, emailsAvailable: true }
    }));
    await page.route('**/api/users/notifications/test-digest', route => {
      testDigestSent = true;
      return route.fulfill({ status: 204, body: '' });
    });
    await page.route('**/api/users/notifications/unsubscribe-all', route => {
      unsubscribedAll = true;
      return route.fulfill({
        json: { weeklyReports: false, weeklyDigestSections: ['PIPELINE'], bookingEmails: false, newOffersBadge: true, emailsAvailable: true }
      });
    });
    await page.route('**/api/users/push/subscriptions', route => route.fulfill({
      json: [{ id: 7, host: 'fcm.googleapis.com', createdAt: '2026-12-01T10:00:00Z' }]
    }));
    await page.route('**/api/users/push/subscriptions/7', route => {
      deviceRevoked = true;
      return route.fulfill({ status: 204, body: '' });
    });
    await page.route('**/api/users/push/test', route => {
      testPushSent = true;
      return route.fulfill({ status: 204, body: '' });
    });

    await page.goto('/profile?tab=security');
    await page.waitForLoadState('networkidle');
    const codeInput = page.locator('app-profile-security input[autocomplete="one-time-code"]');
    await expect(codeInput).toBeVisible();
    await codeInput.fill('123456');
    await page.locator('app-profile-security button[color="warn"]').first().click();
    await expect.poll(() => twoFaDisabled).toBe(true);

    // Switch to Notifications tab
    await page.getByRole('tab', { name: /Notifications/i }).click();
    await expect(page.locator('[data-send-test-digest]')).toBeVisible();
    await page.locator('[data-send-test-digest]').click();
    await expect.poll(() => testDigestSent).toBe(true);

    // Web Push test + revoke registered device
    await expect(page.locator('[data-push-device="7"]')).toBeVisible();
    await page.locator('[data-push-test]').click();
    await expect.poll(() => testPushSent).toBe(true);

    await page.locator('[data-push-device-remove="7"]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').last().click();
    await expect.poll(() => deviceRevoked).toBe(true);
    await expect(page.locator('[data-push-device="7"]')).toHaveCount(0);

    // Unsubscribe from all non-transactional emails
    await page.locator('[data-unsubscribe-all-emails]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').last().click();
    await expect.poll(() => unsubscribedAll).toBe(true);
  });

  test('Public network email unsubscribe pages stop individual streams and support global unsubscribe-all', async ({ page }) => {
    await page.route('**/api/users/capabilities', route => route.fulfill({ json: { admin: false, features: {} } }));

    let msgToken: string | null = null;
    await page.route('**/api/public/network-messages/status', route => route.fulfill({ json: { subscribed: true, language: 'EN' } }));
    await page.route('**/api/public/network-messages/unsubscribe', route => {
      msgToken = route.request().headers()['x-email-token'] ?? null;
      return route.fulfill({ json: { subscribed: false, language: 'EN' } });
    });

    await page.goto('/emails/unsubscribe/network-messages#msg-tok-1');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-unsubscribe]')).toBeVisible();
    await page.locator('[data-unsubscribe]').click();
    await expect(page.locator('[data-unsubscribed]')).toBeVisible();
    expect(msgToken).toBe('msg-tok-1');

    let notifAllToken: string | null = null;
    await page.route('**/api/public/network-notifications/status', route => route.fulfill({ json: { subscribed: true, language: 'EN' } }));
    await page.route('**/api/public/network-notifications/unsubscribe-all', route => {
      notifAllToken = route.request().headers()['x-email-token'] ?? null;
      return route.fulfill({ json: { subscribed: false, language: 'EN' } });
    });

    await page.goto('/emails/unsubscribe/network-notifications#notif-tok-2');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-unsubscribe-all]')).toBeVisible();
    await page.locator('[data-unsubscribe-all]').click();
    await expect(page.locator('[data-unsubscribed]')).toBeVisible();
    expect(notifAllToken).toBe('notif-tok-2');
  });

  test('Kept Word CV translates via AI into English, shows review diff, and downloads updated DOCX', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let translatedLang: string | null = null;
    let downloadedParagraphs: unknown = null;

    await page.route('**/api/users/cv/info', route => route.fulfill({
      json: {
        fileName: 'alice-cv.docx',
        contentType: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
        sizeBytes: 18400,
        keptAt: '2026-12-20T10:00:00Z'
      }
    }));
    await page.route('**/api/ai/kept-cv/translate*', route => {
      translatedLang = new URL(route.request().url()).searchParams.get('language');
      return route.fulfill({
        json: {
          fileName: 'alice-cv.docx',
          cut: false,
          changes: [{ number: 1, before: 'Développeur Java Senior', after: 'Senior Java Engineer' }]
        }
      });
    });
    await page.route('**/api/ai/kept-cv/docx', route => {
      downloadedParagraphs = route.request().postDataJSON();
      return route.fulfill({
        status: 200,
        contentType: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
        body: Buffer.from('PK\x03\x04mockdocx')
      });
    });

    await page.goto('/profile');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-profile-cv-kept]')).toContainText('alice-cv.docx');
    await page.locator('[data-profile-cv-translate]').click();
    await page.locator('[data-profile-cv-translate-into="EN"]').click();
    await expect.poll(() => translatedLang).toBe('EN');

    await expect(page.locator('app-kept-cv-review-dialog')).toBeVisible();
    await expect(page.locator('[data-kept-cv-paragraph="1"]')).toContainText('Senior Java Engineer');
    await page.locator('[data-kept-cv-download]').click();
    await expect.poll(() => downloadedParagraphs).not.toBeNull();
    await expect(page.locator('app-kept-cv-review-dialog')).toHaveCount(0);
  });

  test('Calendar renews booking link, downloads ICS, converts booking to CRM, and Support handles member reply and resolution', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let linkRenewed = false;
    let icsDownloaded = false;
    let bookingConverted = false;

    const bookingPage = {
      slug: 'alice-call-1',
      settings: {
        enabled: true, title: 'Intro call', durationMinutes: 30, bufferMinutes: 15,
        minNoticeHours: 24, maxDaysAhead: 21,
        windows: [{ dayOfWeek: 'MONDAY', startTime: '09:00', endTime: '17:00' }]
      }
    };
    const upcomingCall = {
      id: 91, startsAt: '2027-01-10T10:00:00Z', endsAt: '2027-01-10T10:30:00Z',
      name: 'Clara Recruiter', email: 'clara@esn.example', company: 'ESN Prime', phone: null,
      message: 'Java mission in Paris', cancelledAt: null, contactId: null as number | null, projectId: null as number | null
    };

    await page.route('**/api/users/booking-page', route => route.fulfill({ json: bookingPage }));
    await page.route('**/api/users/booking-page/new-link', route => {
      linkRenewed = true;
      return route.fulfill({ json: { ...bookingPage, slug: 'alice-call-2' } });
    });
    await page.route('**/api/bookings', route => route.fulfill({ json: [upcomingCall] }));
    await page.route('**/api/bookings/91/ics', route => {
      icsDownloaded = true;
      return route.fulfill({ status: 200, contentType: 'text/calendar', body: 'BEGIN:VCALENDAR\nEND:VCALENDAR' });
    });
    await page.route('**/api/bookings/91/convert', route => {
      bookingConverted = true;
      upcomingCall.contactId = 2;
      upcomingCall.projectId = 42;
      return route.fulfill({ json: { booking: upcomingCall, contactId: 2, projectId: 42 } });
    });

    await page.goto('/calendar');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-booking-url]')).toContainText('alice-call-1');

    await page.locator('[data-renew-booking-link]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').last().click();
    await expect.poll(() => linkRenewed).toBe(true);
    await expect(page.locator('[data-booking-url]')).toContainText('alice-call-2');

    await page.locator('[data-booking="91"] [data-booking-ics]').click();
    await expect.poll(() => icsDownloaded).toBe(true);

    await page.locator('[data-booking="91"] [data-booking-convert]').click();
    await page.locator('button[mat-menu-item]').last().click();
    await page.locator('mat-dialog-container button[mat-flat-button]').last().click();
    await expect.poll(() => bookingConverted).toBe(true);

    // Support member reply & mark resolved
    let ticketReplied = false;
    let ticketResolved = false;
    const ticket = {
      id: 501, kind: 'QUESTION', subject: 'Factur-X export question', description: 'How do I attach a PO number?',
      status: 'ANSWERED', createdAt: '2026-12-28T09:00:00Z', answeredAt: '2026-12-28T10:00:00Z',
      answer: 'Set the active PO on the mission.', attachments: [],
      messages: [{ authorRole: 'ADMIN', body: 'Set the active PO on the mission.', sentAt: '2026-12-28T10:00:00Z' }]
    };

    await page.route('**/api/support/requests', route => route.fulfill({ json: [ticket] }));
    await page.route('**/api/support/requests/501/reply', route => {
      ticketReplied = true;
      ticket.messages.push({ authorRole: 'MEMBER', body: 'Got it, thanks!', sentAt: '2026-12-30T09:00:00Z' });
      return route.fulfill({ json: ticket });
    });
    await page.route('**/api/support/requests/501/resolve', route => {
      ticketResolved = true;
      ticket.status = 'CLOSED';
      return route.fulfill({ json: ticket });
    });

    await page.goto('/support');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-support-request="501"]')).toBeVisible();
    await page.locator('[data-support-reply-input="501"]').fill('Got it, thanks!');
    await page.locator('[data-support-reply-send="501"]').click();
    await expect.poll(() => ticketReplied).toBe(true);

    await page.locator('[data-support-resolve="501"]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => ticketResolved).toBe(true);
    await expect(page.locator('[data-support-resolve="501"]')).toHaveCount(0);
  });
});
