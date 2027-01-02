import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { FormBuilder, ReactiveFormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { TranslateModule } from '@ngx-translate/core';
import { Observable, catchError, forkJoin, map, of } from 'rxjs';

import { ContactDto, ContactEmailStatus, DocumentLanguage } from '../../../models';
import { UserProfile } from '../../../models/user-management.models';
import { ContactService } from '../../../services/contact/contact.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { UserManagementService } from '../../../services/user-management/user-management.service';
import { mailtoLink } from '../../utils/email-template';
import { askBeforeClosing } from '../../guards/ask-before-closing';
import { CopyService } from '../../services/copy.service';

/** An email to one of a client's contacts, written by its caller for the contact chosen. */
export interface ClientEmailDialogData {
  /** The title, translated. */
  title: string;
  clientId?: number;
  /** When set, targets this specific contact directly instead of listing all contacts of a client. */
  contactId?: number;
  projectId: number | null;
  /** The language the email is written in (that of its document). */
  language: DocumentLanguage;
  /** Writes the email for the contact's first name, signed. */
  write: (firstName: string | null | undefined, signature: string) => { subject: string; body: string };
  /** The contacts picked first when one matches, by address, name or notes (accounts for a payment reminder). */
  prefer?: RegExp;
  /** Optional custom delivery endpoint (e.g. invoice/quote email with PDF attachment, or autopilot draft send). */
  deliver?: (recipientId: number, payload: { subject: string; body: string; language: DocumentLanguage }) => Observable<unknown>;
  /** Optional translation key noting a PDF attachment included automatically when sending from Indezy. */
  attachmentHintKey?: string;
  /** What to record once it was sent from Indezy, the dialog then closing with its answer (or true when it fails). */
  sent?: () => Observable<unknown>;
}

/**
 * An email about a document to one of its client's contacts with an email (a payment reminder, a quote's follow-up, see
 * docs/features.md#invoices): written by the caller for the contact chosen, opened in the mail app, copied, or sent from
 * Indezy with a copy to the freelancer and recorded in the contact's exchanges.
 */
@Component({
  selector: 'app-client-email-dialog',
  imports: [ReactiveFormsModule, MatButtonModule, MatDialogModule, MatFormFieldModule, MatIconModule, MatInputModule, MatSelectModule, TranslateModule],
  template: `
    <h2 mat-dialog-title>{{ data.title }}</h2>
    <mat-dialog-content>
      <form [formGroup]="form" class="client-email-form">
        <mat-form-field appearance="outline">
          <mat-label>{{ 'emails.recipient' | translate }}</mat-label>
          <mat-select formControlName="recipient" (selectionChange)="write()" data-client-email-recipient>
            @for (contact of contacts; track contact.id) {
              <mat-option [value]="contact.id">{{ contact.firstName }} {{ contact.lastName }} · {{ contact.email }}</mat-option>
            }
            <mat-option [value]="null">{{ 'emails.noRecipient' | translate }}</mat-option>
          </mat-select>
        </mat-form-field>
        @if (contactsFailed) {
          <p class="hint" role="status" data-client-email-contacts-failed>{{ 'emails.clientContactsFailed' | translate }}</p>
        } @else if (loaded && !contacts.length) {
          <p class="hint" role="status" data-client-email-no-contact>{{ 'emails.noClientContact' | translate }}</p>
        }
        <mat-form-field appearance="outline">
          <mat-label>{{ 'emails.subject' | translate }}</mat-label>
          <input matInput formControlName="subject" maxlength="200" data-client-email-subject>
        </mat-form-field>
        <mat-form-field appearance="outline">
          <mat-label>{{ 'emails.body' | translate }}</mat-label>
          <textarea matInput formControlName="body" rows="12" maxlength="5000" data-client-email-body></textarea>
        </mat-form-field>
        @if (status?.available && data.attachmentHintKey) {
          <p class="hint attachment-hint" data-client-email-attachment><mat-icon aria-hidden="true">attach_file</mat-icon>{{ data.attachmentHintKey | translate }}</p>
        }
      </form>
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button type="button" mat-dialog-close>{{ 'common.close' | translate }}</button>
      <button mat-button type="button" (click)="copy()" data-client-email-copy><mat-icon>content_copy</mat-icon>{{ 'emails.copy' | translate }}</button>
      <a mat-stroked-button [href]="mailto" data-client-email-open><mat-icon>open_in_new</mat-icon>{{ 'emails.open' | translate }}</a>
      @if (status?.available) {
        <button mat-flat-button color="primary" type="button" (click)="send()" [disabled]="!canSend" data-client-email-send>
          <mat-icon>send</mat-icon>{{ 'emails.send.button' | translate }}
        </button>
      }
    </mat-dialog-actions>
  `,
  styles: [`
    .client-email-form { display: flex; flex-direction: column; width: 100%; min-width: 0; padding-top: 4px; }
    .hint { margin: -8px 0 12px; color: var(--app-text-muted); font-size: .875rem; }
    .attachment-hint { display: flex; align-items: center; gap: 6px; margin-top: -4px; }
    .attachment-hint mat-icon { font-size: 18px; width: 18px; height: 18px; }
  `],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class ClientEmailDialogComponent implements OnInit {
  readonly data = inject<ClientEmailDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject(MatDialogRef<ClientEmailDialogComponent>, { optional: true });

  constructor() {
    // A click beside the window or Escape asks before losing what was typed.
    askBeforeClosing(this.dialogRef, () => this.form.dirty);
  }

  private readonly contactService = inject(ContactService);
  private readonly users = inject(UserManagementService);
  private readonly notifications = inject(NotificationService);
  private readonly copier = inject(CopyService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);

  readonly form = inject(FormBuilder).nonNullable.group({ recipient: [null as number | null], subject: [''], body: [''] });
  contacts: ContactDto[] = [];
  status: ContactEmailStatus | null = null;
  loaded = false;
  /** The client's contacts could not be read: said so, rather than that it has none. */
  contactsFailed = false;
  sending = false;
  private profile: UserProfile | null = null;

  ngOnInit(): void {
    this.write();
    const contacts$ = this.data.contactId !== undefined ?
      this.contactService.getById(this.data.contactId).pipe(map(contact => [contact]), catchError(() => {
        this.contactsFailed = true;
        return of([] as ContactDto[]);
      })) :
      this.contactService.getByClientId(this.data.clientId!, true).pipe(catchError(() => {
        this.contactsFailed = true;
        return of([] as ContactDto[]);
      }));
    forkJoin({
      contacts: contacts$,
      status: this.contactService.emailStatus().pipe(catchError(() => of(null))),
      profile: this.users.getUserProfile().pipe(map((profile): UserProfile | null => profile), catchError(() => of(null)))
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(({ contacts, status, profile }) => {
      this.contacts = contacts.filter(contact => !!contact.email);
      this.status = status;
      this.profile = profile;
      this.loaded = true;
      const prefer = this.data.prefer;
      const preferred = prefer ? this.contacts.find(contact =>
        prefer.test([contact.email, contact.firstName, contact.lastName, contact.notes].filter(Boolean).join(' '))) : undefined;
      this.form.patchValue({ recipient: (preferred ?? this.contacts[0])?.id ?? null });
      if (!this.form.controls.subject.dirty && !this.form.controls.body.dirty) {
        this.write();
      }
      this.changes.markForCheck();
    });
  }

  /** Writes the email for the chosen recipient, over what was typed. */
  write(): void {
    const recipient = this.recipient();
    const signature = [this.profile?.firstName, this.profile?.lastName].filter(Boolean).join(' ');
    this.form.patchValue(this.data.write(recipient?.firstName, signature));
  }

  get mailto(): string {
    const { subject, body } = this.form.getRawValue();
    return mailtoLink(this.recipient()?.email, subject, body);
  }

  get canSend(): boolean {
    const { subject, body } = this.form.getRawValue();
    return !!this.status?.available && !!this.recipient() && !this.sending && !!subject.trim() && !!body.trim();
  }

  copy(): void {
    const { subject, body } = this.form.getRawValue();
    this.copier.copy(`${subject}\n\n${body}`, 'emails.copied', 'emails.copyError');
  }

  /** Sends the email from Indezy to the contact, recorded in their exchanges, with a copy to the freelancer. */
  send(): void {
    const recipient = this.recipient();
    if (!recipient?.id || !this.canSend) {
      return;
    }
    this.sending = true;
    const { subject, body } = this.form.getRawValue();
    const language: DocumentLanguage = this.data.language === 'EN' ? 'EN' : 'FR';
    const send$ = this.data.deliver ?
      this.data.deliver(recipient.id, { subject, body, language }) :
      this.contactService.sendEmail(recipient.id, { projectId: this.data.projectId, subject, body, track: false, copy: true, language });
    send$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.sending = false;
        this.notifications.success('emails.send.sent', undefined, { name: `${recipient.firstName ?? ''} ${recipient.lastName ?? ''}`.trim() });
        // Sent: the caller records it (left unsaid if that fails, the email being gone).
        if (!this.data.sent) {
          this.dialogRef?.close(true);
          return;
        }
        this.data.sent().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
          next: answer => this.dialogRef?.close(answer ?? true),
          error: (err: unknown) => this.dialogRef?.close(err instanceof HttpErrorResponse && err.status === 409 ? 'conflict' : true)
        });
      },
      error: (error: HttpErrorResponse) => {
        this.sending = false;
        const message: string = error.error?.message ?? '';
        this.notifications.error(message.startsWith('Up to') ? 'emails.send.dailyLimit' : 'emails.send.error');
        this.changes.markForCheck();
      }
    });
  }

  private recipient(): ContactDto | undefined {
    return this.contacts.find(contact => contact.id === this.form.getRawValue().recipient);
  }
}
