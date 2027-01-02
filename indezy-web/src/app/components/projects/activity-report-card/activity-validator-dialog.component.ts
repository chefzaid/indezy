import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatRadioModule } from '@angular/material/radio';
import { MatSelectModule } from '@angular/material/select';
import { TranslateModule } from '@ngx-translate/core';
import { Observable, catchError, forkJoin, map, of } from 'rxjs';
import { ContactDto } from '../../../models';
import { AuthService } from '../../../services/auth/auth.service';
import { ContactService } from '../../../services/contact/contact.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { askBeforeClosing } from '../../../shared/guards/ask-before-closing';
import { trimmed, trimmedEmail } from '../../../shared/utils/trimmed-email';

/** A company whose contacts may validate the reports: the ESN, then the client. */
export interface ValidatorCompany {
  id: number;
  name: string;
}

export interface ActivityValidatorDialogData {
  companies: ValidatorCompany[];
  /** The mission's primary validator, preselected. */
  contactId?: number;
  /** Optional second validator designated on the mission, preselected. */
  secondaryContactId?: number;
  /** Asked on sending the report: it can then go without an email, the link shown to pass on. */
  sending: boolean;
}

/** The contact(s) chosen, or null to send without an email; the dialog answers nothing when cancelled. */
export interface ActivityValidatorChoice {
  contactId: number | null;
  name?: string;
  secondaryContactId?: number | null;
  secondaryName?: string;
}

const NEW_CONTACT = -1;

/**
 * Who validates a mission's activity reports (see docs/features.md#activity-reports): one of the contacts of its ESN or
 * client with an email address, or a new one added here, emailed each month's validation link and PDF.
 */
@Component({
  selector: 'app-activity-validator-dialog',
  imports: [ReactiveFormsModule, MatButtonModule, MatDialogModule, MatFormFieldModule, MatInputModule, MatRadioModule, MatSelectModule,
    TranslateModule],
  template: `
    <h2 mat-dialog-title>{{ 'activityReports.validator.title' | translate }}</h2>
    <mat-dialog-content>
      <p class="intro">{{ 'activityReports.validator.intro' | translate }}</p>
      @if (contactsFailed) {
        <p class="hint" role="status" data-validator-contacts-failed>{{ 'activityReports.validator.contactsFailed' | translate }}</p>
      } @else if (loaded && !withEmail) {
        <p class="hint" role="status" data-validator-no-contact>
          {{ 'activityReports.validator.noContact' | translate:{ companies: companyNames } }}
        </p>
      }
      <form [formGroup]="form" class="validator-form">
        <mat-radio-group formControlName="contactId" class="contacts" [attr.aria-label]="'activityReports.validator.title' | translate">
          @for (contact of contacts; track contact.id) {
            <mat-radio-button [value]="contact.id" [disabled]="!contact.email" [attr.data-validator-contact]="contact.id">
              {{ contact.firstName }} {{ contact.lastName }}
              <span class="detail">· {{ contact.email || ('activityReports.validator.withoutEmail' | translate) }} · {{ contact.clientName }}</span>
            </mat-radio-button>
          }
          <mat-radio-button [value]="newContact" data-validator-new>{{ 'activityReports.validator.newContact' | translate }}</mat-radio-button>
        </mat-radio-group>
        @if (form.controls.contactId.value === newContact) {
          <div class="new-contact" formGroupName="added">
            <mat-form-field appearance="outline">
              <mat-label>{{ 'activityReports.validator.firstName' | translate }}</mat-label>
              <input matInput formControlName="firstName" autocomplete="off" maxlength="100" required data-validator-first-name>
              @if (form.controls.added.controls.firstName.invalid) {
                <mat-error>{{ 'common.required' | translate }}</mat-error>
              }
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>{{ 'activityReports.validator.lastName' | translate }}</mat-label>
              <input matInput formControlName="lastName" autocomplete="off" maxlength="100">
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>{{ 'activityReports.validator.email' | translate }}</mat-label>
              <input matInput type="email" formControlName="email" autocomplete="off" maxlength="255" required data-validator-email>
              @if (form.controls.added.controls.email.hasError('required')) {
                <mat-error>{{ 'common.required' | translate }}</mat-error>
              } @else if (form.controls.added.controls.email.invalid) {
                <mat-error>{{ 'common.invalidEmail' | translate }}</mat-error>
              }
            </mat-form-field>
            @if (data.companies.length > 1) {
              <mat-form-field appearance="outline">
                <mat-label>{{ 'activityReports.validator.company' | translate }}</mat-label>
                <mat-select formControlName="clientId">
                  @for (company of data.companies; track company.id) {
                    <mat-option [value]="company.id">{{ company.name }}</mat-option>
                  }
                </mat-select>
              </mat-form-field>
            }
          </div>
        }
        <mat-form-field appearance="outline" class="secondary-field">
          <mat-label>{{ 'activityReports.validator.secondaryLabel' | translate }}</mat-label>
          <mat-select formControlName="secondaryContactId" data-validator-secondary>
            <mat-option [value]="null">{{ 'activityReports.validator.secondaryNone' | translate }}</mat-option>
            @for (contact of secondaryCandidates; track contact.id) {
              <mat-option [value]="contact.id">
                {{ contact.firstName }} {{ contact.lastName }} · {{ contact.email }} · {{ contact.clientName }}
              </mat-option>
            }
            <mat-option [value]="newContact" data-validator-secondary-new>{{ 'activityReports.validator.newContact' | translate }}</mat-option>
          </mat-select>
        </mat-form-field>
        @if (form.controls.secondaryContactId.value === newContact) {
          <div class="new-contact" formGroupName="addedSecondary" data-validator-secondary-form>
            <mat-form-field appearance="outline">
              <mat-label>{{ 'activityReports.validator.firstName' | translate }}</mat-label>
              <input matInput formControlName="firstName" autocomplete="off" maxlength="100" required data-validator-secondary-first-name>
              @if (form.controls.addedSecondary.controls.firstName.invalid) {
                <mat-error>{{ 'common.required' | translate }}</mat-error>
              }
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>{{ 'activityReports.validator.lastName' | translate }}</mat-label>
              <input matInput formControlName="lastName" autocomplete="off" maxlength="100">
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>{{ 'activityReports.validator.email' | translate }}</mat-label>
              <input matInput type="email" formControlName="email" autocomplete="off" maxlength="255" required data-validator-secondary-email>
              @if (form.controls.addedSecondary.controls.email.hasError('required')) {
                <mat-error>{{ 'common.required' | translate }}</mat-error>
              } @else if (form.controls.addedSecondary.controls.email.invalid) {
                <mat-error>{{ 'common.invalidEmail' | translate }}</mat-error>
              }
            </mat-form-field>
            @if (data.companies.length > 1) {
              <mat-form-field appearance="outline">
                <mat-label>{{ 'activityReports.validator.company' | translate }}</mat-label>
                <mat-select formControlName="clientId">
                  @for (company of data.companies; track company.id) {
                    <mat-option [value]="company.id">{{ company.name }}</mat-option>
                  }
                </mat-select>
              </mat-form-field>
            }
          </div>
        }
      </form>
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button type="button" mat-dialog-close>{{ 'common.cancel' | translate }}</button>
      @if (data.sending) {
        <button mat-stroked-button type="button" (click)="sendWithout()" [disabled]="isSaving" data-validator-without>
          {{ 'activityReports.validator.sendWithout' | translate }}
        </button>
      } @else if (data.contactId) {
        <button mat-stroked-button type="button" (click)="clearValidator()" [disabled]="isSaving" data-validator-clear>
          {{ 'activityReports.validator.clear' | translate }}
        </button>
      }
      <button mat-flat-button color="primary" type="button" (click)="confirm()" [disabled]="!canConfirm || isSaving" data-validator-confirm>
        {{ (data.sending ? 'activityReports.validator.send' : 'activityReports.validator.save') | translate }}
      </button>
    </mat-dialog-actions>
  `,
  styles: [`
    .intro { margin: 0 0 12px; }
    .hint { margin: 0 0 12px; color: var(--app-text-muted); font-size: .875rem; }
    .validator-form { display: flex; flex-direction: column; width: 100%; min-width: 0; }
    .contacts { display: flex; flex-direction: column; align-items: flex-start; margin-bottom: 8px; }
    .detail { color: var(--app-text-muted); font-size: .875rem; }
    .new-contact { display: flex; flex-direction: column; padding-left: 8px; }
    .secondary-field { margin-top: 8px; }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class ActivityValidatorDialogComponent implements OnInit {
  readonly data = inject<ActivityValidatorDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject(MatDialogRef<ActivityValidatorDialogComponent, ActivityValidatorChoice>);
  private readonly contactService = inject(ContactService);
  private readonly auth = inject(AuthService);
  private readonly notifications = inject(NotificationService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);

  readonly newContact = NEW_CONTACT;
  contacts: ContactDto[] = [];
  loaded = false;
  contactsFailed = false;
  isSaving = false;

  readonly form = inject(FormBuilder).nonNullable.group({
    contactId: [null as number | null, Validators.required],
    secondaryContactId: [null as number | null],
    added: inject(FormBuilder).nonNullable.group({
      firstName: ['', trimmed(Validators.required)],
      lastName: [''],
      email: ['', [trimmed(Validators.required), trimmedEmail]],
      clientId: [this.data.companies[0]?.id ?? 0, Validators.required]
    }),
    addedSecondary: inject(FormBuilder).nonNullable.group({
      firstName: ['', trimmed(Validators.required)],
      lastName: [''],
      email: ['', [trimmed(Validators.required), trimmedEmail]],
      clientId: [this.data.companies[0]?.id ?? 0, Validators.required]
    })
  });

  constructor() {
    askBeforeClosing(this.dialogRef, () => !this.isSaving && (this.form.controls.added.dirty || this.form.controls.addedSecondary.dirty));
    this.form.controls.contactId.valueChanges.pipe(takeUntilDestroyed()).subscribe(primary => {
      if (primary !== null && primary !== NEW_CONTACT && primary === this.form.controls.secondaryContactId.value) {
        this.form.controls.secondaryContactId.setValue(null);
      }
    });
  }

  ngOnInit(): void {
    const reads: Observable<ContactDto[]>[] = this.data.companies.map(company => this.contactService.getByClientId(company.id, true).pipe(
      map(contacts => contacts.map(contact => ({ ...contact, clientName: contact.clientName ?? company.name }))),
      catchError(() => {
        this.contactsFailed = true;
        return of([]);
      })));
    forkJoin(reads.length ? reads : [of([])]).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(lists => {
      this.contacts = lists.flat();
      this.loaded = true;
      const preferred = this.contacts.find(contact => contact.id === this.data.contactId && contact.email)
        ?? this.contacts.find(contact => contact.email);
      this.form.controls.contactId.setValue(preferred?.id ?? NEW_CONTACT);
      const secondary = this.contacts.find(contact => contact.id === this.data.secondaryContactId && contact.email && contact.id !== preferred?.id);
      this.form.controls.secondaryContactId.setValue(secondary?.id ?? null);
      this.changes.markForCheck();
    });
  }

  get withEmail(): boolean {
    return this.contacts.some(contact => !!contact.email);
  }

  get secondaryCandidates(): ContactDto[] {
    const primary = this.form.controls.contactId.value;
    return this.contacts.filter(contact => !!contact.email && contact.id !== primary);
  }

  get companyNames(): string {
    return this.data.companies.map(company => company.name).join(', ');
  }

  get canConfirm(): boolean {
    const chosen = this.form.controls.contactId.value;
    const secondary = this.form.controls.secondaryContactId.value;
    const primaryOk = chosen !== null && (chosen !== NEW_CONTACT || this.form.controls.added.valid);
    const secondaryOk = secondary !== NEW_CONTACT || this.form.controls.addedSecondary.valid;
    return primaryOk && secondaryOk;
  }

  sendWithout(): void {
    this.dialogRef.close({ contactId: null });
  }

  clearValidator(): void {
    this.dialogRef.close({ contactId: null, secondaryContactId: null });
  }

  confirm(): void {
    if (this.isSaving) {
      return;
    }
    const chosen = this.form.controls.contactId.value;
    if (!this.canConfirm || chosen === null) {
      return;
    }
    const rawSecondary = this.form.controls.secondaryContactId.value;
    const creatingPrimary = chosen === NEW_CONTACT;
    const creatingSecondary = rawSecondary === NEW_CONTACT;
    const freelanceId = this.auth.getUser()?.id;

    const primary$: Observable<{ contactId: number; name: string }> = creatingPrimary
      ? this.contactService.create({
          firstName: this.form.controls.added.controls.firstName.value.trim(),
          lastName: this.form.controls.added.controls.lastName.value.trim() || null,
          email: this.form.controls.added.controls.email.value.trim(),
          clientId: this.form.controls.added.controls.clientId.value,
          freelanceId
        }).pipe(map(created => ({ contactId: created.id!, name: [created.firstName, created.lastName].filter(Boolean).join(' ') })))
      : of(((): { contactId: number; name: string } => {
          const contact = this.contacts.find(candidate => candidate.id === chosen);
          return { contactId: chosen, name: [contact?.firstName, contact?.lastName].filter(Boolean).join(' ') };
        })());

    const secondary$: Observable<{ secondaryContactId?: number | null; secondaryName?: string }> = creatingSecondary
      ? this.contactService.create({
          firstName: this.form.controls.addedSecondary.controls.firstName.value.trim(),
          lastName: this.form.controls.addedSecondary.controls.lastName.value.trim() || null,
          email: this.form.controls.addedSecondary.controls.email.value.trim(),
          clientId: this.form.controls.addedSecondary.controls.clientId.value,
          freelanceId
        }).pipe(map(created => ({ secondaryContactId: created.id!, secondaryName: [created.firstName, created.lastName].filter(Boolean).join(' ') })))
      : of(((): { secondaryContactId?: number | null; secondaryName?: string } => {
          const secondaryId = rawSecondary && rawSecondary !== chosen ? rawSecondary : null;
          const secondaryContact = secondaryId ? this.contacts.find(candidate => candidate.id === secondaryId) : undefined;
          return secondaryId
            ? { secondaryContactId: secondaryId, secondaryName: [secondaryContact?.firstName, secondaryContact?.lastName].filter(Boolean).join(' ') }
            : (this.data.secondaryContactId ? { secondaryContactId: null } : {});
        })());

    if (!creatingPrimary && !creatingSecondary) {
      forkJoin({ primary: primary$, secondary: secondary$ }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(({ primary, secondary }) =>
        this.dialogRef.close({ ...primary, ...secondary }));
      return;
    }
    this.isSaving = true;
    this.changes.markForCheck();
    forkJoin({ primary: primary$, secondary: secondary$ }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: ({ primary, secondary }) => this.dialogRef.close({ ...primary, ...secondary }),
      error: () => {
        this.isSaving = false;
        this.notifications.error('activityReports.validator.contactError');
        this.changes.markForCheck();
      }
    });
  }
}
