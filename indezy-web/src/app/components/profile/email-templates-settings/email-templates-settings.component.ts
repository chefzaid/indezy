import { ChangeDetectionStrategy, ChangeDetectorRef, Component, OnInit } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { FormBuilder, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule } from '@ngx-translate/core';

import { EmailTemplate } from '../../../models';
import { EmailTemplateService } from '../../../services/email-template/email-template.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { LoadFailedComponent } from '../../../shared/components/load-failed/load-failed.component';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { EMAIL_VARIABLES } from '../../../shared/utils/email-template';
import { HelpLinkComponent } from '../../help/help-link.component';

/** Profile → Emails: the workspace's own email templates, written with variables, added, changed and deleted. */
@Component({
  selector: 'app-email-templates-settings',
  imports: [HelpLinkComponent, LoadFailedComponent, ReactiveFormsModule, MatButtonModule, MatCardModule, MatFormFieldModule, MatIconModule, MatInputModule, MatProgressSpinnerModule, TranslateModule],
  templateUrl: './email-templates-settings.component.html',
  styleUrls: ['./email-templates-settings.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class EmailTemplatesSettingsComponent implements OnInit {
  readonly variables = EMAIL_VARIABLES;
  readonly form: FormGroup;
  templates: EmailTemplate[] = [];
  loading = true;
  loadFailed = false;
  /** The template being written: a saved one's id, 'new', or none while the form is closed. */
  editing: number | 'new' | null = null;
  private editingVersion: number | undefined;
  saving = false;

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
    this.loading = true;
    this.loadFailed = false;
    this.templateService.list().subscribe({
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
    this.form.reset({ name: '', subject: '', body: '' });
  }

  edit(template: EmailTemplate): void {
    this.editing = template.id!;
    this.editingVersion = template.version;
    this.form.reset({ name: template.name, subject: template.subject, body: template.body });
  }

  cancel(): void {
    this.editing = null;
    this.editingVersion = undefined;
  }

  /** A variable as a template writes it: {{name}}. */
  placeholder(variable: string): string {
    return `{{${variable}}}`;
  }

  /** Writes the variable at the end of the message. */
  insert(variable: string): void {
    const body = this.form.get('body')!;
    body.setValue(`${body.value ?? ''}${this.placeholder(variable)}`);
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
    request.subscribe({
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

  remove(template: EmailTemplate): void {
    this.confirmDialog.confirm({
      messageKey: 'emails.settings.deleteConfirm', messageParams: { name: template.name }, danger: true
    }).subscribe(confirmed => {
      if (!confirmed) {
        return;
      }
      this.templateService.delete(template.id!).subscribe({
        next: () => {
          this.show(this.templates.filter(item => item.id !== template.id));
          this.notificationService.success('emails.settings.deleted');
        },
        error: () => this.notificationService.error('emails.settings.deleteError')
      });
    });
  }

  private show(templates: EmailTemplate[]): void {
    this.templates = [...templates].sort((a, b) => a.name.localeCompare(b.name));
    this.changes.markForCheck();
  }
}
