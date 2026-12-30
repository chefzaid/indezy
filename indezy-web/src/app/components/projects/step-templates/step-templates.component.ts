import { ChangeDetectionStrategy, Component, EventEmitter, Input, Output } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatDividerModule } from '@angular/material/divider';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { TranslateModule, TranslateService } from '@ngx-translate/core';

import { PipelineTemplate, ProjectDto } from '../../../models';
import { PipelineTemplateService } from '../../../services/pipeline-template/pipeline-template.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { TemplateSaveDialogComponent } from '../template-save-dialog/template-save-dialog.component';
import { PipelineTemplatesSettingsComponent } from '../../profile/pipeline-templates-settings/pipeline-templates-settings.component';
import { countKey } from '../../../shared/utils/count-key';

/**
 * The steps card's templates menu: applies a saved recruitment process to the opportunity (its client's or ESN's
 * first), saves its steps as one, manages templates, or deletes one.
 */
@Component({
  selector: 'app-step-templates',
  imports: [MatButtonModule, MatDividerModule, MatIconModule, MatMenuModule, TranslateModule],
  templateUrl: './step-templates.component.html',
  styleUrls: ['./step-templates.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class StepTemplatesComponent {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;

  @Input({ required: true }) project!: ProjectDto;
  /** Whether the opportunity has steps to save. */
  @Input() hasSteps = false;
  /** Steps were added from a template. */
  @Output() readonly applied = new EventEmitter<void>();

  templates: PipelineTemplate[] = [];
  loaded = false;

  constructor(
    private readonly templateService: PipelineTemplateService,
    private readonly notificationService: NotificationService,
    private readonly confirmDialog: ConfirmDialogService,
    private readonly dialog: MatDialog,
    private readonly translate: TranslateService
  ) {}

  /** Reads the templates each time the menu opens, the opportunity's client's and ESN's first. */
  load(): void {
    this.templateService.list().subscribe({
      next: templates => {
        const own = new Set<number | undefined>([this.project.clientId, this.project.middlemanId].filter(id => id !== undefined));
        this.templates = [...templates].sort((a, b) =>
          Number(!own.has(a.clientId)) - Number(!own.has(b.clientId)) || a.name.localeCompare(b.name));
        this.loaded = true;
      },
      error: () => this.notificationService.error('steps.templates.loadError')
    });
  }

  apply(template: PipelineTemplate): void {
    if (this.hasSteps) {
      this.confirmDialog.confirm({
        titleKey: 'steps.templates.applyConfirmTitle',
        messageKey: 'steps.templates.applyConfirm',
        messageParams: { name: template.name, count: template.steps.length },
        confirmKey: 'steps.templates.applyAdd'
      }).subscribe(confirmed => {
        if (confirmed) {
          this.performApply(template);
        }
      });
      return;
    }
    this.performApply(template);
  }

  private performApply(template: PipelineTemplate): void {
    this.templateService.apply(template.id, this.project.id!).subscribe({
      next: steps => {
        this.notificationService.successText(
          this.translate.instant(countKey('steps.templates.applied', steps.length), { count: steps.length, name: template.name }), 3000);
        this.applied.emit();
      },
      error: () => this.notificationService.error('steps.templates.applyError')
    });
  }

  save(): void {
    this.dialog.open(TemplateSaveDialogComponent, { data: this.project, width: '460px', maxWidth: '95vw', autoFocus: 'first-tabbable' });
  }

  manage(): void {
    this.dialog.open(PipelineTemplatesSettingsComponent, { width: '680px', maxWidth: '95vw', autoFocus: false })
      .afterClosed()
      .subscribe(() => this.load());
  }

  readonly deletingTemplateIds = new Set<number>();

  remove(template: PipelineTemplate, event: Event): void {
    event.stopPropagation();
    if (this.deletingTemplateIds.has(template.id)) {
      return;
    }
    this.confirmDialog.confirm({
      messageKey: 'steps.templates.deleteConfirm', messageParams: { name: template.name }, danger: true
    }).subscribe(confirmed => {
      if (!confirmed || this.deletingTemplateIds.has(template.id)) {
        return;
      }
      this.deletingTemplateIds.add(template.id);
      this.templateService.delete(template.id).subscribe({
        next: () => {
          this.deletingTemplateIds.delete(template.id);
          this.templates = this.templates.filter(item => item.id !== template.id);
          this.notificationService.success('steps.templates.deleted');
        },
        error: () => {
          this.deletingTemplateIds.delete(template.id);
          this.notificationService.error('steps.templates.deleteError');
        }
      });
    });
  }
}
