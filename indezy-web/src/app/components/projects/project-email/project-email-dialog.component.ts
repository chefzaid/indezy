import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, Inject, Injector, LOCALE_ID, OnInit, ProviderToken, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe, formatDate, formatNumber } from '@angular/common';
import { FormBuilder, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { HttpErrorResponse } from '@angular/common/http';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatMenuModule } from '@angular/material/menu';
import { MatSelectModule } from '@angular/material/select';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { documentLanguage, resolvedLocale } from '../../../shared/locale/app-locale';
import { catchError, forkJoin, map, Observable, of, OperatorFunction } from 'rxjs';

import { BookingPage, ContactDto, CvProfile, CvVersion, EmailTemplate, ProfileCv, ProjectDto } from '../../../models';
import { BookingService } from '../../../services/booking/booking.service';
import { CvProfileService } from '../../../services/cv-profile/cv-profile.service';
import { CvVersionService } from '../../../services/cv-profile/cv-version.service';
import { ProfileCvService } from '../../../services/profile-cv/profile-cv.service';
import { ContactEmailStatus } from '../../../models/contact.models';
import { AI_POLISH_TONES, AiPolishTone } from '../../../models/ai.models';
import { AiService, aiErrorKey } from '../../../services/ai/ai.service';
import { UserProfile } from '../../../models/user-management.models';
import { ContactService } from '../../../services/contact/contact.service';
import { EmailTemplateService } from '../../../services/email-template/email-template.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { UserManagementService } from '../../../services/user-management/user-management.service';
import { EMAIL_VARIABLES, EmailValues, fillTemplate, mailtoLink } from '../../../shared/utils/email-template';
import { askBeforeClosing } from '../../../shared/guards/ask-before-closing';

/** The templates always offered, in the interface language (translation keys under emails.builtIn). */
export const BUILT_IN_EMAILS = ['followUp', 'rateProposal', 'availability', 'rateReview'];

/** A message written beforehand (the thank-you of an interview's debrief), offered first as the template "This message". */
export interface EmailDraft {
  subject: string;
  body: string;
}

const DRAFT = 'draft';

/** A template to pick: a built-in one by its key, or one of the workspace's own. */
interface TemplateChoice {
  key: string;
  name: string;
  subject: string;
  body: string;
}

/**
 * Writes an email about an opportunity from a template: the recipient among the contacts of its client and ESN, the
 * variables filled from the opportunity, the contact and the profile, then the message opened in the mail app or copied.
 */
@Component({
  selector: 'app-project-email-dialog',
  imports: [DatePipe, ReactiveFormsModule, MatDialogModule, MatButtonModule, MatCheckboxModule, MatFormFieldModule, MatIconModule, MatInputModule,
    MatMenuModule, MatSelectModule, TranslateModule],
  templateUrl: './project-email-dialog.component.html',
  styles: [`
    .email-form { display: flex; flex-direction: column; width: 100%; min-width: 0; padding-top: 4px; }
    .missing { margin: 0 0 8px; color: var(--app-warning, #b45309); font-size: .875rem; }
    .polish { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 8px; margin: -4px 0 12px; }
    .polish-note { color: var(--app-text-muted); font-size: .8125rem; }
    .send-options { display: flex; flex-direction: column; gap: 2px; margin-bottom: 4px; }
    .cv-choice { margin: 4px 0 4px 40px; max-width: calc(100% - 40px); }
    .cv-options-row { display: flex; flex-wrap: wrap; gap: 8px; margin: 4px 0 4px 40px; max-width: calc(100% - 40px); }
    .cv-options-row mat-form-field { flex: 1 1 140px; }
    .send-hint { margin: 0 0 0 40px; color: var(--app-text-muted); font-size: .8125rem; }
    .refused { display: flex; align-items: center; gap: 6px; margin: -8px 0 12px; color: var(--app-warning, #b45309); font-size: .875rem; }
    .overwrite-warning { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 10px; padding: 8px 12px; margin-bottom: 12px;
      border-radius: var(--app-radius, 6px); border: 1px solid var(--app-warning, #b45309); font-size: .875rem; }
  `],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class ProjectEmailDialogComponent implements OnInit {
  readonly form: FormGroup;
  templates: TemplateChoice[] = [];
  contacts: ContactDto[] = [];
  /** Whether the email can go from Indezy; null until known or when it cannot be read. */
  sending: ContactEmailStatus | null = null;
  sendingNow = false;
  readonly tones = AI_POLISH_TONES;
  polishing = false;
  /** The subject and message before the last polish, to undo it. */
  beforePolish: { subject: string; body: string } | null = null;
  /** Shown when switching template or recipient would overwrite manual or AI edits. */
  overwriteWarning = false;
  private lastFilled: { subject: string; body: string } | null = null;
  private readonly ai = inject(AiService);
  private readonly cvVersions = inject(CvVersionService);
  private readonly injector = inject(Injector);
  /** The CV versions kept with the opportunity, the latest first: the one attached to an email is picked among them. */
  versions: CvVersion[] = [];
  /** Active CV profiles of the workspace that can also be attached directly. */
  cvProfiles: CvProfile[] = [];
  /** Uploaded Kept CV file, when present. */
  keptCv: ProfileCv | null = null;
  private bookingPage: BookingPage | null = null;
  private profile: UserProfile | null = null;
  private readonly dialogRef = inject<MatDialogRef<ProjectEmailDialogComponent>>(MatDialogRef, { optional: true });
  private readonly destroyRef = inject(DestroyRef);

  constructor(
    fb: FormBuilder,
    @Inject(MAT_DIALOG_DATA) readonly project: Partial<ProjectDto> & { role?: string; emailTemplate?: string; draft?: EmailDraft; contact?: ContactDto; defaultContactId?: number },
    @Inject(LOCALE_ID) private readonly locale: string,
    private readonly contactService: ContactService,
    private readonly templateService: EmailTemplateService,
    private readonly userService: UserManagementService,
    private readonly notificationService: NotificationService,
    private readonly translate: TranslateService,
    private readonly changes: ChangeDetectorRef
  ) {
    this.form = fb.group({ template: [project.draft ? DRAFT : BUILT_IN_EMAILS.includes(project.emailTemplate ?? '') ? project.emailTemplate : BUILT_IN_EMAILS[0]],
      recipient: [null], subject: ['', Validators.maxLength(200)], body: ['', Validators.maxLength(5000)], track: [false], copy: [true], dossier: [false], cv: ['closest'],
      cvLayout: ['NAMED'], cvFormat: ['PDF'] });
    // A click beside the window or Escape asks before losing what was typed.
    askBeforeClosing(this.dialogRef, () => this.form.dirty);
  }

  private optionalService<T>(token: ProviderToken<T>): T | null {
    try {
      return this.injector.get(token);
    } catch {
      return null;
    }
  }

  ngOnInit(): void {
    this.contactService.emailStatus().pipe(catchError(() => of(null)), takeUntilDestroyed(this.destroyRef)).subscribe(status => {
      this.sending = status;
      this.changes.markForCheck();
    });
    const cvProfileService = this.optionalService(CvProfileService);
    cvProfileService?.list(true).pipe(catchError(() => of([])), takeUntilDestroyed(this.destroyRef)).subscribe(profiles => {
      this.cvProfiles = profiles.filter(p => !p.archived);
      this.changes.markForCheck();
    });
    const profileCvService = this.optionalService(ProfileCvService);
    profileCvService?.info?.().pipe(catchError(() => of(null)), takeUntilDestroyed(this.destroyRef)).subscribe(cv => {
      this.keptCv = cv;
      this.changes.markForCheck();
    });
    const bookingService = this.optionalService(BookingService);
    bookingService?.page().pipe(catchError(() => of(null)), takeUntilDestroyed(this.destroyRef)).subscribe(page => {
      this.bookingPage = page;
      if (this.lastFilled && !this.hasEdits()) {
        this.fill();
      }
      this.changes.markForCheck();
    });
    // The CV attached is the opportunity's latest version when it keeps one; without, the profile closest to it.
    if (this.project.id) {
      this.cvVersions.list(this.project.id).pipe(catchError(() => of([])), takeUntilDestroyed(this.destroyRef)).subscribe(versions => {
        this.versions = versions;
        if (versions.length) {
          this.form.controls['cv'].setValue(versions[0].id);
        }
        this.changes.markForCheck();
      });
    }
    let failed = false;
    const recover = <T>(fallback: T): OperatorFunction<T, T> => catchError(() => {
      failed = true;
      return of(fallback);
    });
    const clientIds = [...new Set([this.project.middlemanId, this.project.clientId].filter((id): id is number => !!id))];
    const contacts: Observable<ContactDto[]> = clientIds.length ?
      forkJoin(clientIds.map(id => this.contactService.getByClientId(id).pipe(recover<ContactDto[]>([])))).pipe(map(lists => lists.flat())) :
      of(this.project.contact ? [this.project.contact] : []);
    forkJoin({
      contacts,
      own: this.templateService.list().pipe(recover<EmailTemplate[]>([])),
      profile: this.userService.getUserProfile().pipe(map((profile): UserProfile | null => profile), recover<UserProfile | null>(null))
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(({ contacts, own, profile }) => {
      const merged = this.project.contact && !contacts.some(c => c.id === this.project.contact?.id)
        ? [this.project.contact, ...contacts]
        : contacts;
      this.contacts = merged.filter(contact => !!contact.email);
      this.profile = profile;
      const draft = this.project.draft;
      this.templates = [
        ...(draft ? [{ key: DRAFT, name: this.translate.instant('emails.draft'), subject: draft.subject, body: draft.body }] : []),
        ...BUILT_IN_EMAILS.map(key => ({
          key,
          name: this.translate.instant(`emails.builtIn.${key}.name`),
          subject: this.translate.instant(`emails.builtIn.${key}.subject`),
          body: this.translate.instant(`emails.builtIn.${key}.body`)
        })),
        ...own.map(template => ({ key: `own-${template.id}`, name: template.name, subject: template.subject, body: template.body }))
      ];
      // Someone who asked not to be contacted is never the one picked first unless explicitly targeted.
      const preferredId = this.project.defaultContactId ?? this.project.contact?.id;
      const preferred = preferredId ? this.contacts.find(c => c.id === preferredId) : undefined;
      const first = preferred ?? this.contacts.find(contact => !contact.doNotContact);
      this.form.patchValue({ recipient: first?.id ?? null }, { emitEvent: false });
      this.fill();
      if (failed) {
        this.notificationService.error('emails.loadError');
      }
      this.changes.markForCheck();
    });
  }

  /** Called from template/recipient selects: warns before overwriting manual or AI-polished edits. */
  onSelectionChange(): void {
    if (this.hasEdits()) {
      this.overwriteWarning = true;
      return;
    }
    this.fill();
  }

  /** Replaces the current manual/AI edits with the newly chosen template and recipient. */
  confirmOverwrite(): void {
    this.overwriteWarning = false;
    this.beforePolish = null;
    this.fill();
  }

  /** Keeps current subject and body as typed and dismisses the overwrite warning. */
  keepEdits(): void {
    this.overwriteWarning = false;
  }

  private hasEdits(): boolean {
    if (this.beforePolish) {
      return true;
    }
    if (!this.lastFilled) {
      return false;
    }
    return this.form.value.subject !== this.lastFilled.subject || this.form.value.body !== this.lastFilled.body;
  }

  /** Writes the chosen template for the chosen recipient, over what was typed. */
  fill(): void {
    const template = this.templates.find(choice => choice.key === this.form.value.template);
    if (!template) {
      return;
    }
    const values = this.values();
    const subject = fillTemplate(template.subject, values);
    const body = fillTemplate(template.body, values);
    this.lastFilled = { subject, body };
    this.overwriteWarning = false;
    this.form.patchValue({ subject, body });
  }

  /** Whether the message still names a variable without a value. */
  get missing(): boolean {
    const text = `${this.form.value.subject} ${this.form.value.body}`;
    return EMAIL_VARIABLES.some(variable => new RegExp(`\\{\\{\\s*${variable}\\s*\\}\\}`).test(text));
  }

  get mailto(): string {
    return mailtoLink(this.recipient()?.email, this.form.value.subject, this.form.value.body);
  }

  /** Polishes the subject and message with AI in the tone chosen, keeping their {{variables}}; undone by {@link undoPolish}. */
  polish(tone: AiPolishTone): void {
    const { subject, body } = this.form.value as { subject: string; body: string };
    if (!body?.trim() || this.polishing) {
      return;
    }
    this.polishing = true;
    this.ai.polish(subject ?? '', body, tone).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: draft => {
        this.polishing = false;
        this.beforePolish = { subject, body };
        this.form.patchValue({ subject: draft.subject || subject, body: draft.body });
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.polishing = false;
        this.notificationService.error(aiErrorKey(error));
        this.changes.markForCheck();
      }
    });
  }

  undoPolish(): void {
    if (this.beforePolish) {
      this.form.patchValue(this.beforePolish);
      this.beforePolish = null;
    }
  }

  /** Whether the email can go from Indezy now: email is set up, a recipient is chosen and nothing is left to fill. */
  get canSend(): boolean {
    return !!this.sending?.available && !!this.recipient() && !this.missing && !this.sendingNow &&
      !!this.form.value.subject?.trim() && !!this.form.value.body?.trim();
  }

  /** Sends the email through Indezy, recorded as an exchange with the recipient. */
  send(): void {
    const recipient = this.recipient();
    if (!recipient?.id || !this.canSend) {
      return;
    }
    this.sendingNow = true;
    const value = this.form.value;
    const dossier = !!value.dossier;
    const cvValue = value.cv;
    const useKeptCv = dossier && cvValue === 'kept';
    const cvProfileId = dossier && typeof cvValue === 'string' && cvValue.startsWith('p:') ? Number(cvValue.slice(2)) : null;
    const payload = {
      projectId: this.project.id ?? null,
      subject: value.subject,
      body: value.body,
      track: !!value.track,
      copy: !!value.copy,
      language: documentLanguage(this.translate),
      dossier,
      cvVersionId: dossier && typeof cvValue === 'number' ? cvValue : null,
      ...(cvProfileId !== null ? { cvProfileId } : {}),
      ...(dossier && !useKeptCv && value.cvLayout === 'ANONYMOUS' ? { cvLayout: 'ANONYMOUS' as const } : {}),
      ...(dossier && !useKeptCv && value.cvFormat === 'DOCX' ? { cvFormat: 'DOCX' as const } : {}),
      ...(useKeptCv ? { useKeptCv: true } : {})
    };
    this.contactService.sendEmail(recipient.id, payload).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.sendingNow = false;
        this.notificationService.success('emails.send.sent', undefined, { name: `${recipient.firstName ?? ''} ${recipient.lastName ?? ''}`.trim() });
        this.dialogRef?.close(true);
      },
      error: (error: HttpErrorResponse) => {
        this.sendingNow = false;
        const message: string = error.error?.message ?? '';
        this.notificationService.error(message.startsWith('Up to') ? 'emails.send.dailyLimit' : 'emails.send.error');
        this.changes.markForCheck();
      }
    });
  }

  copy(): void {
    globalThis.navigator.clipboard.writeText(`${this.form.value.subject}\n\n${this.form.value.body}`).then(
      () => this.notificationService.success('emails.copied'),
      () => this.notificationService.error('emails.copyError'));
  }

  /** The recipient chosen, when they asked not to be contacted: written to only to answer them. */
  refused(): ContactDto | undefined {
    const recipient = this.recipient();
    return recipient?.doNotContact ? recipient : undefined;
  }

  private recipient(): ContactDto | undefined {
    return this.contacts.find(contact => contact.id === this.form.value.recipient);
  }

  private values(): EmailValues {
    const contact = this.recipient();
    const profile = this.profile;
    const publicProfile = profile?.publicProfileSlug
      ? `${globalThis.location.origin}/p/${profile.publicProfileSlug}` : undefined;
    const bookingLink = this.bookingPage?.settings.enabled && this.bookingPage.slug
      ? `${globalThis.location.origin}/book/${this.bookingPage.slug}` : undefined;
    const activeLocale = resolvedLocale(this.translate, this.locale);
    return {
      firstName: contact?.firstName,
      lastName: contact?.lastName,
      company: contact?.clientName ?? this.project.middlemanName ?? this.project.clientName,
      endClient: this.project.clientName,
      role: this.project.role,
      rate: this.project.pricingKind === 'FORFAIT' && this.project.fixedBudget
        ? `${formatNumber(this.project.fixedBudget, activeLocale, '1.0-0')} €`
        : this.project.dailyRate ? `${formatNumber(this.project.dailyRate, activeLocale, '1.0-0')} €` : undefined,
      availability: profile?.availabilityDate ? formatDate(profile.availabilityDate, 'longDate', activeLocale) : undefined,
      myName: profile ? `${profile.firstName ?? ''} ${profile.lastName ?? ''}` : undefined,
      myPhone: profile?.phone,
      myEmail: profile?.email,
      myTitle: profile?.position,
      publicProfile,
      bookingLink,
      // Who keeps the recipient's details, why, and how to see or erase them (GDPR article 14).
      privacyNotice: profile ? this.translate.instant('emails.privacyNotice', { name: `${profile.firstName ?? ''} ${profile.lastName ?? ''}`.trim(),
        basis: this.translate.instant(`contacts.privacy.bases.${contact?.legalBasis ?? 'LEGITIMATE_INTEREST'}`).toLowerCase() }) : undefined
    };
  }
}
