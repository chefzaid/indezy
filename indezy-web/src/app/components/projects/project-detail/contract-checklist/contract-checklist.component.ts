import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, EventEmitter, Input, OnChanges, Output, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatDialog } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { TranslateModule } from '@ngx-translate/core';
import { CONTRACT_POINTS, ContractCheck, ContractPoint, ProjectDto } from '../../../../models/project.models';
import { NotificationService } from '../../../../services/notification/notification.service';
import { ProjectService } from '../../../../services/project/project.service';
import { ContractAnalysisDialogComponent } from './contract-analysis-dialog.component';

/** A won mission's contract checklist: each point ticked once checked in the contract, with what the contract says. */
@Component({
  selector: 'app-contract-checklist',
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [FormsModule, MatButtonModule, MatCardModule, MatCheckboxModule, MatFormFieldModule, MatIconModule, MatInputModule, TranslateModule],
  templateUrl: './contract-checklist.component.html',
  styleUrl: './contract-checklist.component.scss'
})
export class ContractChecklistComponent implements OnChanges {
  private readonly projectService = inject(ProjectService);
  private readonly notifications = inject(NotificationService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly dialog = inject(MatDialog, { optional: true });
  private readonly destroyRef = inject(DestroyRef);
  private saveSub?: Subscription;
  private saving = false;
  private pendingSave = false;

  openAnalyzer(): void {
    if (!this.project?.id || !this.dialog) {
      return;
    }
    this.dialog.open(ContractAnalysisDialogComponent, {
      data: { project: this.project },
      width: '660px',
      maxWidth: '96vw'
    }).afterClosed().pipe(takeUntilDestroyed(this.destroyRef)).subscribe((updated?: ProjectDto | 'conflict') => {
      if (updated === 'conflict') {
        this.conflict.emit();
        return;
      }
      if (updated) {
        this.project = updated;
        this.ngOnChanges();
        this.changed.emit(updated);
        this.changes.markForCheck();
      }
    });
  }

  @Input({ required: true }) project!: ProjectDto;
  @Output() readonly changed = new EventEmitter<ProjectDto>();
  @Output() readonly conflict = new EventEmitter<void>();

  checks: ContractCheck[] = [];

  ngOnChanges(): void {
    const saved = new Map((this.project.contractChecks ?? []).map(check => [check.point, check] as const));
    this.checks = CONTRACT_POINTS.map(point => ({ point, checked: saved.get(point)?.checked ?? false, note: saved.get(point)?.note ?? '' }));
  }

  get checkedCount(): number {
    return this.checks.filter(check => check.checked).length;
  }

  toggle(point: ContractPoint, checked: boolean): void {
    this.checks = this.checks.map(check => check.point === point ? { ...check, checked } : check);
    this.save();
  }

  /** Saves a note once it is left, if it changed. */
  saveNote(point: ContractPoint, note: string): void {
    const saved = (this.project.contractChecks ?? []).find(check => check.point === point)?.note ?? '';
    if (note.trim() === saved.trim()) {
      return;
    }
    this.checks = this.checks.map(check => check.point === point ? { ...check, note } : check);
    this.save();
  }

  private save(): void {
    if (this.saving) {
      this.pendingSave = true;
      return;
    }
    const checks = this.checks.filter(check => check.checked || check.note?.trim())
      .map(check => ({ point: check.point, checked: check.checked, note: check.note?.trim() || null }));
    this.saving = true;
    this.pendingSave = false;
    const save$ = this.project.version !== undefined
      ? this.projectService.replaceContractChecks(this.project.id!, checks, this.project.version)
      : this.projectService.replaceContractChecks(this.project.id!, checks);
    this.saveSub = save$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: project => {
        this.saving = false;
        this.project = { ...this.project, contractChecks: project.contractChecks ?? [], version: project.version ?? this.project.version };
        this.changed.emit(this.project);
        this.changes.markForCheck();
        if (this.pendingSave) {
          this.save();
        }
      },
      error: (error: { status?: number }) => {
        this.saving = false;
        this.pendingSave = false;
        this.notifications.error(error?.status === 409 ? 'errors.recordChangedMeanwhile' : 'projects.contract.saveError');
        if (error?.status === 409) {
          this.conflict.emit();
        }
        this.ngOnChanges();
        this.changes.markForCheck();
      }
    });
  }
}
