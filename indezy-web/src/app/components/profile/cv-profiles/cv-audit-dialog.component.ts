import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MAT_DIALOG_DATA, MatDialogModule } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule } from '@ngx-translate/core';
import { CvAudit, CvAuditFinding, CvProfile } from '../../../models';
import { CvProfileService } from '../../../services/cv-profile/cv-profile.service';
import { countKey } from '../../../shared/utils/count-key';

/**
 * A CV profile's dossier checked before it goes out (see docs/features.md#cv-profiles), named or anonymized, without AI:
 * the names an anonymized one still gives first, then what weakens it, its length.
 */
@Component({
  selector: 'app-cv-audit-dialog',
  imports: [FormsModule, MatButtonModule, MatButtonToggleModule, MatDialogModule, MatIconModule, MatProgressSpinnerModule, TranslateModule],
  template: `
    <h2 mat-dialog-title>{{ 'cvAudit.title' | translate:{ name: profile.name } }}</h2>
    <mat-dialog-content>
      <mat-button-toggle-group [(ngModel)]="layout" (change)="load()" [attr.aria-label]="'cvShares.layout' | translate" data-cv-audit-layout>
        <mat-button-toggle value="ANONYMOUS">{{ 'cvShares.anonymous' | translate }}</mat-button-toggle>
        <mat-button-toggle value="NAMED">{{ 'cvShares.named' | translate }}</mat-button-toggle>
      </mat-button-toggle-group>
      @if (failed) {
        <div class="failed" role="alert" data-cv-audit-error>
          <mat-icon aria-hidden="true">error</mat-icon>
          <span>{{ 'cvAudit.error' | translate }}</span>
          <button mat-button type="button" (click)="load()" data-cv-audit-retry>{{ 'common.retry' | translate }}</button>
        </div>
      } @else if (!audit) {
        <div class="busy"><mat-spinner diameter="28" [attr.aria-label]="'common.loading' | translate"></mat-spinner></div>
      } @else {
        <p class="pages" data-cv-audit-pages>{{ countKey('cvAudit.pages', audit.pages) | translate:{ count: audit.pages } }}</p>
        @if (!audit.findings.length) {
          <p class="clean" role="status" data-cv-audit-clean><mat-icon aria-hidden="true">verified</mat-icon>{{ 'cvAudit.clean' | translate }}</p>
        }
        <ul class="findings">
          @for (finding of audit.findings; track $index) {
            <li [class]="finding.severity.toLowerCase()" [attr.data-cv-audit-finding]="finding.check">
              <mat-icon aria-hidden="true">{{ icon(finding) }}</mat-icon>
              <span>
                <span class="cdk-visually-hidden">{{ 'cvAudit.severity.' + finding.severity | translate }}:</span>
                {{ 'cvAudit.checks.' + finding.check | translate:{ block: finding.block ?? '', detail: finding.detail ?? '' } }}
              </span>
            </li>
          }
        </ul>
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button type="button" mat-dialog-close>{{ 'common.close' | translate }}</button>
    </mat-dialog-actions>
  `,
  styles: [`
    .busy { display: flex; justify-content: center; padding: 24px; }
    .failed { display: flex; align-items: center; gap: 8px; padding: 12px 0; color: var(--app-danger); }
    .pages { margin: 12px 0 4px; color: var(--app-text-muted); }
    .clean { display: flex; align-items: center; gap: 6px; color: var(--mat-sys-primary); }
    .findings { list-style: none; margin: 8px 0 0; padding: 0; }
    .findings li { display: flex; gap: 8px; align-items: flex-start; padding: 6px 0; border-top: 1px solid var(--app-border); }
    .findings mat-icon { flex: none; width: 20px; height: 20px; font-size: 20px; }
    .error mat-icon { color: var(--app-danger); }
    .warning mat-icon { color: var(--mat-sys-tertiary); }
    .info mat-icon { color: var(--app-text-muted); }
  `],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class CvAuditDialogComponent {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;

  private readonly service = inject(CvProfileService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private loadSub?: Subscription;
  readonly profile = inject<{ profile: CvProfile }>(MAT_DIALOG_DATA).profile;

  layout: 'NAMED' | 'ANONYMOUS' = 'ANONYMOUS';
  audit: CvAudit | null = null;
  failed = false;

  constructor() {
    this.load();
  }

  load(): void {
    this.loadSub?.unsubscribe();
    this.audit = null;
    this.failed = false;
    this.loadSub = this.service.audit(this.profile.id, this.layout).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: audit => {
        this.audit = audit;
        this.failed = false;
        this.changes.markForCheck();
      },
      error: () => {
        this.audit = null;
        this.failed = true;
        this.changes.markForCheck();
      }
    });
  }

  icon(finding: CvAuditFinding): string {
    return finding.severity === 'ERROR' ? 'error' : finding.severity === 'WARNING' ? 'warning' : 'info';
  }
}
