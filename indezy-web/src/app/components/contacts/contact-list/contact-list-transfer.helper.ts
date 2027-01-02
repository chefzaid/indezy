import { MatDialog } from '@angular/material/dialog';
import { Subject, takeUntil } from 'rxjs';
import { ContactDto } from '../../../models';
import { AuthService } from '../../../services/auth/auth.service';
import { ContactService } from '../../../services/contact/contact.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { saveBlob } from '../../../shared/utils/download-file';
import { ContactImportDialogComponent, ContactImportDialogResult } from '../contact-import-dialog/contact-import-dialog.component';

export type ContactSortBy = 'name' | 'client' | 'lastContact';

export interface ContactImportContext {
  readonly authService: AuthService;
  readonly dialog: MatDialog;
  readonly contactService: ContactService;
  readonly notificationService: NotificationService;
  readonly destroy$: Subject<void>;
  readonly selectedClient: number | '';
  readonly reload: () => void;
}

export function compareContacts(
  a: ContactDto,
  b: ContactDto,
  sortBy: ContactSortBy,
  getFullName: (contact: ContactDto) => string
): number {
  if (sortBy === 'client') {
    const cmp = (a.clientName ?? '').localeCompare(b.clientName ?? '');
    return cmp !== 0 ? cmp : getFullName(a).localeCompare(getFullName(b));
  }
  if (sortBy === 'lastContact') {
    const aDate = a.lastContactedOn ?? '';
    const bDate = b.lastContactedOn ?? '';
    if (aDate !== bDate) {
      return bDate.localeCompare(aDate);
    }
  }
  return getFullName(a).localeCompare(getFullName(b));
}

export function exportContactsCsv(contacts: ContactDto[]): void {
  const headers = ['First name', 'Last name', 'Job title', 'Email', 'Phone', 'Company', 'Last contact', 'Do not contact', 'Notes'];
  const escape = (value: string): string => {
    const safe = /^[=+\-@\t\r]/.test(value) ? `'${value}` : value;
    return `"${safe.replaceAll('"', '""')}"`;
  };
  const rows = contacts.map(c => [
    c.firstName ?? '',
    c.lastName ?? '',
    c.jobTitle ?? '',
    c.email ?? '',
    c.phone ?? '',
    c.clientName ?? '',
    c.lastContactedOn ?? '',
    c.doNotContact ? 'Yes' : 'No',
    c.notes ?? ''
  ].map(escape).join(';'));
  const csv = `\uFEFF${headers.map(escape).join(';')}\r\n${rows.join('\r\n')}`;
  saveBlob(new Blob([csv], { type: 'text/csv;charset=utf-8' }), 'contacts.csv');
}

export function exportContactsVcard(contacts: ContactDto[], getFullName: (contact: ContactDto) => string): void {
  const esc = (v: string | null | undefined): string =>
    (v ?? '').replaceAll('\\', '\\\\').replaceAll('\r\n', '\\n').replaceAll('\n', '\\n').replaceAll(';', '\\;').replaceAll(',', '\\,');
  const cards = contacts.map(c => {
    const lines = [
      'BEGIN:VCARD',
      'VERSION:3.0',
      `N:${esc(c.lastName)};${esc(c.firstName)};;;`,
      `FN:${esc(getFullName(c))}`
    ];
    if (c.clientName) { lines.push(`ORG:${esc(c.clientName)}`); }
    if (c.jobTitle) { lines.push(`TITLE:${esc(c.jobTitle)}`); }
    if (c.email) { lines.push(`EMAIL;TYPE=INTERNET:${esc(c.email)}`); }
    if (c.phone) { lines.push(`TEL;TYPE=CELL:${esc(c.phone)}`); }
    if (c.notes) { lines.push(`NOTE:${esc(c.notes)}`); }
    lines.push('END:VCARD');
    return lines.join('\r\n');
  });
  saveBlob(new Blob([cards.join('\r\n') + '\r\n'], { type: 'text/vcard;charset=utf-8' }), 'contacts.vcf');
}

export function openContactImportDialog(ctx: ContactImportContext): void {
  const freelanceId = ctx.authService.getUser()?.id;
  if (!freelanceId) {
    return;
  }
  ctx.dialog.open(ContactImportDialogComponent, { width: '560px', maxWidth: '95vw', data: { showCompanyOptions: true } })
    .afterClosed()
    .pipe(takeUntil(ctx.destroy$))
    .subscribe((result?: string | ContactImportDialogResult) => {
      if (!result) {
        return;
      }
      const content = typeof result === 'string' ? result : result.content;
      const newClientsFinal = typeof result === 'string' ? undefined : result.newClientsFinal;
      const defaultCity = typeof result === 'string' ? undefined : result.defaultCity;
      const defaultClientId = ctx.selectedClient !== '' ? ctx.selectedClient : null;
      ctx.contactService.importForFreelance(freelanceId, content, defaultClientId, newClientsFinal, defaultCity)
        .pipe(takeUntil(ctx.destroy$))
        .subscribe({
          next: imported => {
            ctx.notificationService.success(
              'contacts.import.result',
              4500,
              { imported: imported.imported, skipped: imported.skipped }
            );
            ctx.reload();
          },
          error: (err: { status?: number }) => ctx.notificationService.error(
            err?.status === 400 ? 'contacts.import.tooMany' : 'contacts.import.error'
          )
        });
    });
}
