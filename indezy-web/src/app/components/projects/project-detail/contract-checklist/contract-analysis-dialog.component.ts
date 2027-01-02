import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { ContractAnalysisResult, ContractFinding, ProjectDto } from '../../../../models';
import { ContractAnalysisService } from '../../../../services/contract-analysis/contract-analysis.service';
import { NotificationService } from '../../../../services/notification/notification.service';
import { askBeforeClosing } from '../../../../shared/guards/ask-before-closing';

export interface ContractAnalysisDialogData {
  project: ProjectDto;
}

@Component({
  selector: 'app-contract-analysis-dialog',
  imports: [
    FormsModule,
    MatDialogModule,
    MatButtonModule,
    MatCheckboxModule,
    MatIconModule,
    MatProgressSpinnerModule,
    TranslateModule
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>
      <mat-icon aria-hidden="true">policy</mat-icon>
      {{ 'contractAnalysis.title' | translate }}
    </h2>
    <mat-dialog-content class="analysis-content" data-contract-analysis-dialog>
      <p class="disclaimer" role="note">{{ 'contractAnalysis.disclaimer' | translate }}</p>

      <div class="upload-row">
        <input type="file" accept=".pdf,.docx" (change)="onFileSelected($event)" [attr.aria-label]="'contractAnalysis.chooseFile' | translate" data-contract-file-input>
        @if (analyzing) {
          <mat-spinner diameter="24" [attr.aria-label]="'common.loading' | translate"></mat-spinner>
        }
      </div>

      @if (errorMessage) {
        <p class="error" role="alert">{{ errorMessage }}</p>
      }

      @if (result; as r) {
        <p class="summary">{{ r.summary }}</p>

        @if (r.purchaseOrder; as po) {
          <div class="apply-item">
            <mat-checkbox [(ngModel)]="applyPo">
              <strong>{{ 'contractAnalysis.createPo' | translate }}:</strong>
              {{ po.number || 'PO' }}
              @if (po.dayCeiling) { · {{ po.dayCeiling }} {{ 'common.days' | translate }} }
              @if (po.amountCeiling) { · {{ po.amountCeiling }} € }
              @if (po.paymentTermDays) { · {{ po.paymentTermDays }} {{ 'common.days' | translate }} }
            </mat-checkbox>
          </div>
        }

        @if (r.nonSolicitationMonths) {
          <div class="apply-item">
            <mat-checkbox [(ngModel)]="applyNonSolicit">
              <strong>{{ 'contractAnalysis.applyNonSolicit' | translate: { months: r.nonSolicitationMonths } }}</strong>
            </mat-checkbox>
          </div>
        }

        @if (r.missionEndDate) {
          <div class="apply-item">
            <mat-checkbox [(ngModel)]="applyEndDate">
              <strong>{{ 'contractAnalysis.applyEndDate' | translate: { date: r.missionEndDate } }}</strong>
            </mat-checkbox>
          </div>
        }

        @if (r.findings.length) {
          <div class="findings-list" data-contract-findings>
            @for (f of r.findings; track $index) {
              <div class="finding" [class]="'sev-' + f.severity.toLowerCase()">
                <div class="f-head">
                  <mat-checkbox [checked]="selectedFindingIndexes.has($index)" (change)="toggleFinding($index, $event.checked)">
                    <span class="sev-badge">{{ 'contractAnalysis.severities.' + f.severity | translate }}</span>
                    <strong>{{ f.title }}</strong>
                  </mat-checkbox>
                </div>
                <p class="f-exp">{{ f.explanation }}</p>
                @if (f.quote) {
                  <blockquote class="f-quote">« {{ f.quote }} »</blockquote>
                }
              </div>
            }
          </div>
        }
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button type="button" mat-dialog-close>{{ 'common.close' | translate }}</button>
      @if (result) {
        <button mat-flat-button color="primary" type="button" (click)="applySelected()" [disabled]="applying" data-contract-apply>
          <mat-icon>done_all</mat-icon>{{ 'contractAnalysis.apply' | translate }}
        </button>
      }
    </mat-dialog-actions>
  `,
  styles: [`
    h2[mat-dialog-title] { display: flex; align-items: center; gap: 8px; }
    .analysis-content { display: flex; flex-direction: column; gap: 12px; min-width: min(560px, 85vw); }
    .disclaimer { margin: 0; padding: 8px 10px; border-radius: 6px; background: var(--app-chip-neutral-bg); font-size: 0.8125rem; }
    .upload-row { display: flex; align-items: center; gap: 12px; }
    .error { color: var(--app-danger); margin: 0; font-size: 0.875rem; }
    :host-context(.dark-theme) .error { color: #fca5a5; }
    .summary { margin: 0; font-weight: 500; }
    .apply-item { padding: 6px 10px; border-radius: 6px; background: var(--app-chip-indigo-bg); }
    .findings-list { display: flex; flex-direction: column; gap: 8px; }
    .finding { padding: 10px 12px; border-radius: 8px; background: var(--app-chip-neutral-bg); }
    .finding.sev-risk { border-left: 4px solid #dc2626; }
    .finding.sev-watch { border-left: 4px solid #f59e0b; }
    .finding.sev-ok { border-left: 4px solid #10b981; }
    .sev-badge { display: inline-block; padding: 1px 6px; margin-right: 6px; border-radius: 4px; font-size: 0.7rem; font-weight: 700; background: var(--app-subtle); border: 1px solid var(--app-border); }
    .f-exp { margin: 4px 0 0 28px; font-size: 0.8125rem; }
    .f-quote { margin: 6px 0 0 28px; padding-left: 8px; border-left: 2px solid rgba(128,128,128,0.4); font-size: 0.78rem; opacity: 0.85; }
  `]
})
export class ContractAnalysisDialogComponent {
  readonly data = inject<ContractAnalysisDialogData>(MAT_DIALOG_DATA);
  private readonly ref = inject(MatDialogRef<ContractAnalysisDialogComponent>);

  constructor() {
    askBeforeClosing(this.ref, () => !this.applying && this.result !== null);
  }
  private readonly api = inject(ContractAnalysisService);
  private readonly notifications = inject(NotificationService);
  private readonly translate = inject(TranslateService);
  private readonly cdr = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);

  analyzing = false;
  applying = false;
  errorMessage: string | null = null;
  result: ContractAnalysisResult | null = null;

  applyPo = true;
  applyNonSolicit = true;
  applyEndDate = false;
  selectedFindingIndexes = new Set<number>();

  onFileSelected(event: Event): void {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    if (!file || !this.data.project.id || this.analyzing) {
      return;
    }
    this.analyzing = true;
    this.errorMessage = null;
    this.result = null;
    this.cdr.markForCheck();
    this.api.analyze(this.data.project.id, file).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: res => {
        this.analyzing = false;
        this.result = res;
        this.applyPo = !!res.purchaseOrder?.number;
        this.applyNonSolicit = !!res.nonSolicitationMonths;
        this.applyEndDate = !!res.missionEndDate;
        this.selectedFindingIndexes = new Set(res.findings.map((_, i) => i));
        this.cdr.markForCheck();
      },
      error: err => {
        this.analyzing = false;
        this.errorMessage = err?.error?.message ?? this.translate.instant('contractAnalysis.analyzeError');
        this.cdr.markForCheck();
      }
    });
  }

  toggleFinding(index: number, checked: boolean): void {
    if (checked) {
      this.selectedFindingIndexes.add(index);
    } else {
      this.selectedFindingIndexes.delete(index);
    }
  }

  applySelected(): void {
    if (!this.result || !this.data.project.id || this.applying) {
      return;
    }
    const chosen: ContractFinding[] = this.result.findings.filter((_, i) => this.selectedFindingIndexes.has(i));
    const checks = chosen.map(f => ({
      point: f.point,
      checked: f.severity === 'OK',
      note: `[${f.severity}] ${f.title}: ${f.explanation}`.slice(0, 500)
    }));
    this.applying = true;
    this.cdr.markForCheck();
    this.api.apply(this.data.project.id, {
      applyPurchaseOrder: this.applyPo && !!this.result.purchaseOrder?.number,
      purchaseOrder: this.result.purchaseOrder,
      applyNonSolicitation: this.applyNonSolicit && !!this.result.nonSolicitationMonths,
      nonSolicitationMonths: this.result.nonSolicitationMonths,
      applyEndDate: this.applyEndDate && !!this.result.missionEndDate,
      missionEndDate: this.result.missionEndDate,
      checks,
      version: this.data.project.version
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: res => {
        this.applying = false;
        this.notifications.success('contractAnalysis.applied');
        this.ref.close(res.project);
      },
      error: (error: { status?: number }) => {
        this.applying = false;
        this.notifications.error(error?.status === 409 ? 'errors.recordChangedMeanwhile' : 'contractAnalysis.applyError');
        if (error?.status === 409) {
          this.ref.close('conflict');
          return;
        }
        this.cdr.markForCheck();
      }
    });
  }
}
