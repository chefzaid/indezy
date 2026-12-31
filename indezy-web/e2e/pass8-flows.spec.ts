import { expect, test } from './fixtures';
import { mockWorkspaceSession } from './helpers/workspace';
import { mockWorkspaceData } from './helpers/workspace-data';

test.describe('Pass 8 extended end-to-end flows', () => {
  test('Contacts CSV/vCard bulk import dialog imports workspace contacts and refreshes list', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const contacts = [
      { id: 1, firstName: 'Claire', lastName: 'Martin', email: 'claire@acme.test', clientId: 1, clientName: 'Acme', freelanceId: 1 }
    ];
    let importPayload: Record<string, unknown> | null = null;
    await page.route('**/api/contacts/by-freelance/1*', route => route.fulfill({ json: contacts }));
    await page.route('**/api/contacts/import/by-freelance/1', async route => {
      importPayload = route.request().postDataJSON() as Record<string, unknown>;
      contacts.push({ id: 2, firstName: 'Jean', lastName: 'Dupont', email: 'jean@newco.fr', clientId: 9, clientName: 'NewCo', freelanceId: 1 });
      await route.fulfill({ json: { imported: 1, skipped: 0, total: 1 } });
    });

    await page.goto('/contacts');
    await page.waitForLoadState('networkidle');
    await expect(page.getByText('Claire Martin')).toBeVisible();

    await page.getByRole('button', { name: /Import/i }).click();
    await expect(page.locator('mat-dialog-container')).toBeVisible();
    await page.locator('[data-import-default-city]').fill('Lyon');
    await page.locator('mat-dialog-container textarea').fill('First Name,Last Name,Email,Company\nJean,Dupont,jean@newco.fr,NewCo');
    await page.locator('mat-dialog-container button[color="primary"]').click();

    await expect.poll(() => importPayload?.['defaultCity']).toBe('Lyon');
    await expect(page.getByText('Jean Dupont')).toBeVisible();
  });

  test('Mission End and Resume workflow on a won opportunity', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const wonProject: Record<string, unknown> = {
      id: 77,
      role: 'Staff Java Architect',
      dailyRate: 750,
      status: 'WON',
      startDate: '2026-01-15',
      clientId: 1,
      clientName: 'Acme',
      freelanceId: 1,
      version: 1,
      endedOn: null,
      endReason: null
    };
    let endPayload: Record<string, unknown> | null = null;
    let resumed = false;

    await page.route('**/api/projects/77', async route => {
      await route.fulfill({ json: wonProject });
    });
    await page.route('**/api/projects/77/end', async route => {
      endPayload = route.request().postDataJSON() as Record<string, unknown>;
      wonProject['endedOn'] = endPayload['endedOn'];
      wonProject['endReason'] = endPayload['reason'];
      wonProject['version'] = 2;
      await route.fulfill({ json: wonProject });
    });
    await page.route('**/api/projects/77/resume*', async route => {
      expect(new URL(route.request().url()).searchParams.get('version')).toBe('2');
      resumed = true;
      wonProject['endedOn'] = null;
      wonProject['endReason'] = null;
      wonProject['version'] = 3;
      await route.fulfill({ json: wonProject });
    });

    await page.goto('/projects/77');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-mission-end]')).toBeVisible();

    await page.locator('[data-mission-end]').click();
    await expect(page.locator('[data-mission-end-reason]')).toBeVisible();
    await page.locator('[data-mission-end-reason]').fill('Mission completed ahead of schedule');
    await page.locator('[data-mission-end-confirm]').click();

    await expect.poll(() => endPayload?.['reason']).toBe('Mission completed ahead of schedule');
    await expect(page.locator('[data-mission-ended]')).toContainText('Mission completed ahead of schedule');

    await page.locator('[data-mission-resume]').click();
    await expect.poll(() => resumed).toBe(true);
    await expect(page.locator('[data-mission-end]')).toBeVisible();
  });

  test('CRUD forms submit client edit, contact create, and source create/edit', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let clientUpdated = false;
    let contactCreated = false;
    let sourceCreated = false;
    let sourceUpdated = false;

    await page.route('**/api/clients/1', async route => {
      if (route.request().method() === 'PUT') {
        clientUpdated = true;
        await route.fulfill({ json: { id: 1, companyName: 'Acme Updated', city: 'Paris', isFinal: true, freelanceId: 1, version: 2 } });
      } else {
        await route.fulfill({ json: { id: 1, companyName: 'Acme', city: 'Paris', isFinal: true, freelanceId: 1, version: 1 } });
      }
    });
    await page.route('**/api/contacts', async route => {
      if (route.request().method() === 'POST') {
        contactCreated = true;
        await route.fulfill({ status: 201, json: { id: 50, firstName: 'Luc', lastName: 'Moreau', email: 'luc@acme.test', clientId: 1, freelanceId: 1 } });
      } else {
        await route.continue();
      }
    });
    await page.route('**/api/sources', async route => {
      if (route.request().method() === 'POST') {
        sourceCreated = true;
        await route.fulfill({ status: 201, json: { id: 30, name: 'Direct Network', type: 'NETWORK', freelanceId: 1 } });
      } else {
        await route.continue();
      }
    });
    await page.route('**/api/sources/30', async route => {
      if (route.request().method() === 'PUT') {
        sourceUpdated = true;
        await route.fulfill({ json: { id: 30, name: 'Direct Network v2', type: 'NETWORK', freelanceId: 1, version: 2 } });
      } else {
        await route.fulfill({ json: { id: 30, name: 'Direct Network', type: 'NETWORK', freelanceId: 1, version: 1 } });
      }
    });

    // 1. Edit Client
    await page.goto('/clients/1/edit');
    await page.waitForLoadState('networkidle');
    await page.locator('input[formcontrolname="companyName"]').fill('Acme Updated');
    await page.locator('button[type="submit"]').click();
    await expect.poll(() => clientUpdated).toBe(true);

    // 2. Create Contact under client
    await page.goto('/clients/1/contacts/new');
    await page.waitForLoadState('networkidle');
    await page.locator('input[formcontrolname="firstName"]').fill('Luc');
    await page.locator('input[formcontrolname="lastName"]').fill('Moreau');
    await page.locator('input[formcontrolname="email"]').fill('luc@acme.test');
    await page.locator('button[type="submit"]').click();
    await expect.poll(() => contactCreated).toBe(true);

    // 3. Create Source
    await page.goto('/sources/new');
    await page.waitForLoadState('networkidle');
    await page.locator('input[formcontrolname="name"]').fill('Direct Network');
    await page.locator('button[type="submit"]').click();
    await expect.poll(() => sourceCreated).toBe(true);

    // 4. Edit Source
    await page.goto('/sources/30/edit');
    await page.waitForLoadState('networkidle');
    await page.locator('input[formcontrolname="name"]').fill('Direct Network v2');
    await page.locator('button[type="submit"]').click();
    await expect.poll(() => sourceUpdated).toBe(true);
  });

  test('Profile uploads avatar and triggers GDPR workspace export', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let avatarUploaded = false;
    let exported = false;

    await page.route('**/api/users/avatar', async route => {
      if (route.request().method() === 'POST') {
        avatarUploaded = true;
        await route.fulfill({ json: { avatarUrl: 'data:image/png;base64,iVBORw0KGgo=' } });
      } else {
        await route.fulfill({ status: 204, body: '' });
      }
    });
    await page.route('**/api/users/export', async route => {
      exported = true;
      await route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({ exportedAt: '2026-12-30T10:00:00Z', user: { email: 'alice@example.test' } })
      });
    });

    await page.goto('/profile?tab=personal');
    await page.waitForLoadState('networkidle');
    const png1x1 = Buffer.from(
      'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=',
      'base64'
    );
    await page.locator('input[type="file"][accept*="image"]').setInputFiles({
      name: 'avatar.png',
      mimeType: 'image/png',
      buffer: png1x1
    });
    await expect.poll(() => avatarUploaded).toBe(true);

    await page.goto('/profile?tab=account');
    await page.waitForLoadState('networkidle');
    await page.getByRole('button', { name: /Export/i }).first().click();
    await expect.poll(() => exported).toBe(true);
  });

  test('Project steps card patches status, reorders steps, and downloads ICS', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const steps = [
      { id: 101, title: 'HR Screening', date: '2026-11-10T10:00:00', status: 'PLANNED', projectId: 42, version: 1, stepOrder: 0 },
      { id: 102, title: 'Tech Deep Dive', date: '2026-11-12T14:00:00', status: 'PLANNED', projectId: 42, version: 1, stepOrder: 1 }
    ];
    let patchedStatus: string | null = null;
    let reorderedIds: number[] | null = null;
    let icsRequested = false;

    await page.route('**/api/interview-steps/by-project/42/ordered', route => route.fulfill({ json: steps }));
    await page.route('**/api/interview-steps/101/status*', async route => {
      patchedStatus = new URL(route.request().url()).searchParams.get('status');
      steps[0].status = patchedStatus ?? 'VALIDATED';
      steps[0].version = 2;
      await route.fulfill({ json: steps[0] });
    });
    await page.route('**/api/interview-steps/by-project/42/reorder', async route => {
      const body = route.request().postDataJSON() as { stepIds: number[] };
      reorderedIds = body.stepIds;
      await route.fulfill({ json: [steps[1], steps[0]] });
    });
    await page.route('**/api/interview-steps/*/ics', async route => {
      icsRequested = true;
      await route.fulfill({ status: 200, contentType: 'text/calendar', body: 'BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nSUMMARY:HR Screening\r\nEND:VEVENT\r\nEND:VCALENDAR' });
    });

    await page.goto('/projects/42');
    await page.waitForLoadState('networkidle');
    await expect(page.getByText('HR Screening')).toBeVisible();

    // Quick status patch via status menu
    await page.locator('.steps-card .status-trigger').first().click();
    await page.locator('.mat-mdc-menu-panel button[mat-menu-item]:not([disabled])').first().click();
    await expect.poll(() => patchedStatus).not.toBeNull();

    // Reorder step 2 up
    await page.locator('[data-step-move-up]').nth(1).click();
    await expect.poll(() => reorderedIds).toEqual([102, 101]);

    // Download .ics
    await page.locator('.steps-card .step-actions button', { has: page.locator('mat-icon', { hasText: /^event$/ }) }).first().click();
    await expect.poll(() => icsRequested).toBe(true);
  });

  test('Inline preview dialogs for compliance & project attachments and English /en/facturx-checker', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    // 1. Project attachment inline preview dialog
    const pngBytes = Buffer.from(
      'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=',
      'base64'
    );
    await page.route('**/api/projects/42/attachments', route => route.fulfill({
      json: [{ id: 88, projectId: 42, fileName: 'diagram.png', contentType: 'image/png', sizeBytes: pngBytes.length, inline: true, createdAt: '2026-12-01T10:00:00Z' }]
    }));
    await page.route('**/api/projects/attachments/88/content', route => route.fulfill({
      status: 200,
      contentType: 'image/png',
      body: pngBytes
    }));

    await page.goto('/projects/42');
    await page.waitForLoadState('networkidle');
    await page.locator('.attachment-open', { hasText: 'diagram.png' }).click();
    await expect(page.locator('mat-dialog-container')).toBeVisible();
    await expect(page.locator('mat-dialog-container')).toContainText('diagram.png');
    await page.locator('mat-dialog-container button[mat-dialog-close], mat-dialog-container button').first().click();

    // 2. Compliance document inline preview dialog
    await page.route('**/api/compliance-documents', route => route.fulfill({
      json: [{
        id: 91, type: 'KBIS', label: 'Extrait Kbis', fileName: 'kbis.png', contentType: 'image/png',
        sizeBytes: pngBytes.length, inline: true, expiresOn: '2027-06-01', uploadedAt: '2026-12-01T10:00:00Z', validity: 'VALID'
      }]
    }));
    await page.route('**/api/compliance-packs', route => route.fulfill({ json: [] }));
    await page.route('**/api/trainings*', route => route.fulfill({ json: [] }));
    await page.route('**/api/compliance-documents/91/content', route => route.fulfill({
      status: 200,
      contentType: 'image/png',
      body: pngBytes
    }));

    await page.goto('/documents');
    await page.waitForLoadState('networkidle');
    await page.locator('[data-document="91"] button').click();
    await page.locator('[data-preview-document]').click();
    await expect(page.locator('mat-dialog-container')).toBeVisible();
    await expect(page.locator('mat-dialog-container')).toContainText('kbis.png');
    await page.locator('mat-dialog-container button[mat-dialog-close], mat-dialog-container button').first().click();

    // 3. Public English Factur-X checker (/en/facturx-checker)
    await page.route('**/api/public/tools/facturx-check', route => route.fulfill({
      json: {
        overallStatus: 'PASS',
        pdfA3: true,
        hasFacturXml: true,
        detectedProfile: 'EN16931',
        pageCount: 1,
        extracted: {
          invoiceNumber: 'INV-2026-042',
          issueDate: '2026-12-15',
          dueDate: '2027-01-15',
          currency: 'EUR',
          sellerName: 'Alice Studio SASU',
          sellerId: '12345678900012',
          buyerName: 'Acme Corp',
          totalHt: '5000.00',
          totalVat: '1000.00',
          totalTtc: '6000.00'
        },
        checks: [
          { code: 'PDF_A3', status: 'PASS', detail: 'Embedded XML detected' },
          { code: 'EN16931_TOTALS', status: 'PASS', detail: 'HT + VAT = TTC' }
        ]
      }
    }));

    await page.goto('/en/facturx-checker');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-public-facturx-checker]')).toBeVisible();
    await page.locator('[data-public-facturx-checker] input[type="file"]').setInputFiles({
      name: 'invoice-042.pdf',
      mimeType: 'application/pdf',
      buffer: Buffer.from('%PDF-1.4\n%%EOF')
    });
    await expect(page.locator('[data-facturx-report]')).toBeVisible();
    await expect(page.locator('[data-facturx-report]')).toContainText('INV-2026-042');
  });
});
