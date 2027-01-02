import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, ElementRef, OnInit, ViewChild, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { FormBuilder, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatMenuModule } from '@angular/material/menu';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { EmailTemplate } from '../../../models';
import { EmailTemplateService } from '../../../services/email-template/email-template.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { LoadFailedComponent } from '../../../shared/components/load-failed/load-failed.component';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { EMAIL_VARIABLES, EmailValues, fillTemplate } from '../../../shared/utils/email-template';
import { BUILT_IN_EMAILS } from '../../projects/project-email/project-email-dialog.component';
import { HelpLinkComponent } from '../../help/help-link.component';

const SAMPLE_PREVIEW_VALUES: EmailValues = {
  firstName: 'Camille',
  lastName: 'Laurent',
  company: 'Alten',
  endClient: 'Airbus',
  role: 'Lead Java / Angular',
  rate: '650 €',
  availability: '1 September 2026',
  myName: 'Ada Lovelace',
  myPhone: '06 12 34 56 78',
  myEmail: 'ada@example.test',
  myTitle: 'Senior Full-Stack Engineer',
  publicProfile: 'https://indezy.swirlit.dev/p/ada-lovelace',
  bookingLink: 'https://indezy.swirlit.dev/book/ada-call',
  privacyNotice: 'Your details are kept for our exchanges.'
};

/** Profile → Emails: the workspace's own email templates, written with variables, added, changed and deleted. */
@Component({
  selector: 'app-email-templates-settings',
  imports: [
    HelpLinkComponent, LoadFailedComponent, ReactiveFormsModule, MatButtonModule, MatCardModule, MatFormFieldModule,
    MatIconModule, MatInputModule, MatMenuModule, MatProgressSpinnerModule, TranslateModule
  ],
  templateUrl: './email-templates-settings.component.html',
  styleUrls: ['./email-templates-settings.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class EmailTemplatesSettingsComponent implements OnInit {
  readonly variables = EMAIL_VARIABLES;
  readonly builtInKeys = BUILT_IN_EMAILS;
  readonly form: FormGroup;
  templates: EmailTemplate[] = [];
  loading = true;
  loadFailed = false;
  /** The template being written: a saved one's id, 'new', or none while the form is closed. */
  editing: number | 'new' | null = null;
  private editingVersion: number | undefined;
  saving = false;
  /** Which field receives variable chip insertions (updated on focus). */
  activeField: 'subject' | 'body' = 'body';
  showPreview = false;

  @ViewChild('subjectInput') private subjectInput?: ElementRef<HTMLInputElement>;
  @ViewChild('bodyInput') private bodyInput?: ElementRef<HTMLTextAreaElement>;

  private readonly translate = inject(TranslateService);
  private readonly destroyRef = inject(DestroyRef);
  private loadSub?: Subscription;

  constructor(
    fb: FormBuilder,
    private readonly templateService: EmailTemplateService,
    private readonly notificationService: NotificationService,
    private readonly confirmDialog: ConfirmDialogService,
    private readonly changes: ChangeDetectorRef
  ) {
    this.form = fb.group({
      name: ['', [Validators.required, Validators.maxLength(100)]],
      subject: ['', [Validators.required, Validators.maxLength(200)]],
      body: ['', [Validators.required, Validators.maxLength(5000)]]
    });
  }

  ngOnInit(): void {
    this.loadTemplates();
  }

  loadTemplates(): void {
    this.loadSub?.unsubscribe();
    this.loading = true;
    this.loadFailed = false;
    this.loadSub = this.templateService.list().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: templates => {
        this.loading = false;
        this.loadFailed = false;
        this.show(templates);
      },
      error: () => {
        this.loading = false;
        this.loadFailed = true;
        this.notificationService.error('emails.settings.loadError');
        this.changes.markForCheck();
      }
    });
  }

  add(): void {
    this.editing = 'new';
    this.editingVersion = undefined;
    this.activeField = 'body';
    this.showPreview = false;
    this.form.reset({ name: '', subject: '', body: '' });
  }

  /** Starts a new custom template cloned from one of the built-in templates in the current UI language. */
  cloneBuiltIn(key: string): void {
    this.editing = 'new';
    this.editingVersion = undefined;
    this.activeField = 'body';
    this.showPreview = false;
    const baseName = this.translate.instant(`emails.builtIn.${key}.name`);
    this.form.reset({
      name: this.translate.instant('emails.settings.clonedName', { name: baseName }),
      subject: this.translate.instant(`emails.builtIn.${key}.subject`),
      body: this.translate.instant(`emails.builtIn.${key}.body`)
    });
    this.form.markAsDirty();
  }

  edit(template: EmailTemplate): void {
    this.editing = template.id!;
    this.editingVersion = template.version;
    this.activeField = 'body';
    this.showPreview = false;
    this.form.reset({ name: template.name, subject: template.subject, body: template.body });
  }

  cancel(): void {
    this.editing = null;
    this.editingVersion = undefined;
    this.showPreview = false;
  }

  /** A variable as a template writes it: {{name}}. */
  placeholder(variable: string): string {
    return `{{${variable}}}`;
  }

  /** Inserts the variable at the caret position of the focused field (subject or body) and marks the form dirty. */
  insert(variable: string): void {
    const field = this.activeField;
    const control = this.form.get(field)!;
    const current = String(control.value ?? '');
    const token = this.placeholder(variable);
    const el = field === 'subject' ? this.subjectInput?.nativeElement : this.bodyInput?.nativeElement;
    const start = el?.selectionStart ?? current.length;
    const end = el?.selectionEnd ?? start;
    const next = `${current.slice(0, start)}${token}${current.slice(end)}`;
    control.setValue(next);
    control.markAsDirty();
    this.form.markAsDirty();
    if (el) {
      const caret = start + token.length;
      try {
        el.focus();
        el.setSelectionRange(caret, caret);
      } catch {
        // Non-focusable or detached element in tests.
      }
    }
  }

  get previewSubject(): string {
    return fillTemplate(String(this.form.get('subject')?.value ?? ''), SAMPLE_PREVIEW_VALUES);
  }

  get previewBody(): string {
    return fillTemplate(String(this.form.get('body')?.value ?? ''), SAMPLE_PREVIEW_VALUES);
  }

  /** Whether leaving would lose a template being written, changed and not saved. */
  hasUnsavedChanges(): boolean {
    return this.editing !== null && this.form.dirty;
  }

  save(): void {
    if (this.form.invalid || this.saving || this.editing === null) {
      this.form.markAllAsTouched();
      return;
    }
    this.saving = true;
    const template: EmailTemplate = {
      ...this.form.value,
      ...(this.editing !== 'new' && this.editingVersion !== undefined ? { version: this.editingVersion } : {})
    };
    const isUpdate = this.editing !== 'new';
    const request = isUpdate ? this.templateService.update(this.editing as number, template) : this.templateService.create(template);
    request.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: saved => {
        this.saving = false;
        this.editing = null;
        this.editingVersion = undefined;
        this.show([...this.templates.filter(item => item.id !== saved.id), saved]);
        this.notificationService.success('emails.settings.saved');
      },
      error: (error: HttpErrorResponse) => {
        this.saving = false;
        if (error.status === 409 && String(error.error?.message).includes('already named')) {
          this.form.get('name')!.setErrors({ taken: true });
        } else if (error.status === 409 && (isUpdate || String(error.error?.message).startsWith('This record changed meanwhile'))) {
          this.notificationService.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe(() => {
              this.editing = null;
              this.editingVersion = undefined;
              this.loadTemplates();
            });
        } else {
          this.notificationService.error(error.status === 409 ? 'emails.settings.limit' : 'emails.settings.saveError');
        }
        this.changes.markForCheck();
      }
    });
  }

  readonly deletingIds = new Set<number>();

  remove(template: EmailTemplate): void {
    if (template.id === undefined || this.deletingIds.has(template.id)) {
      return;
    }
    const id = template.id;
    this.confirmDialog.confirm({
      messageKey: 'emails.settings.deleteConfirm', messageParams: { name: template.name }, danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.deletingIds.has(id)) {
        return;
      }
      this.deletingIds.add(id);
      this.templateService.delete(id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.deletingIds.delete(id);
          this.show(this.templates.filter(item => item.id !== id));
          this.notificationService.success('emails.settings.deleted');
        },
        error: () => {
          this.deletingIds.delete(id);
          this.notificationService.error('emails.settings.deleteError');
        }
      });
    });
  }

  private show(templates: EmailTemplate[]): void {
    this.templates = [...templates].sort((a, b) => a.name.localeCompare(b.name));
    this.changes.markForCheck();
  }
}
