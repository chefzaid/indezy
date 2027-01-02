import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, Injector, OnInit, ProviderToken, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DecimalPipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialog, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { documentLanguage } from '../../locale/app-locale';
import { catchError, of, switchMap } from 'rxjs';
import { AiNegotiation, ProjectDto } from '../../../models';
import { AiService, aiErrorKey } from '../../../services/ai/ai.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ProjectService } from '../../../services/project/project.service';
import { ProjectEmailDialogComponent } from '../../../components/projects/project-email/project-email-dialog.component';
import { CopyService } from '../../services/copy.service';
import { askBeforeClosing } from '../../guards/ask-before-closing';

export interface AiNegotiationDialogData {
  projectId: number;
}

/**
 * Prepares the rate negotiation of an opportunity with AI (see docs/features.md#ai-features): the counter-offer, the
 * rate to walk away below, the ESN's margin and the arguments for the call, with actions to copy, save as note, apply
 * as asked rate, or draft a counter-offer email.
 */
@Component({
  selector: 'app-ai-negotiation-dialog',
  imports: [DecimalPipe, MatButtonModule, MatDialogModule, MatIconModule, MatProgressSpinnerModule, TranslateModule],
  template: `
    <h2 mat-dialog-title>{{ 'ai.negotiation.title' | translate }}</h2>
    <mat-dialog-content>
      @if (preparing) {
        <div class="busy"><mat-spinner diameter="28" [attr.aria-label]="'ai.negotiation.busy' | translate"></mat-spinner></div>
      } @else if (preparation; as preparation) {
        <dl class="figures" data-ai-negotiation>
          <div><dt>{{ 'ai.negotiation.counter' | translate }}</dt><dd data-ai-negotiation-counter>{{ preparation.counterOffer | number:'1.0-0' }} €</dd></div>
          <div><dt>{{ 'ai.negotiation.walkAway' | translate }}</dt><dd>{{ preparation.walkAway | number:'1.0-0' }} €</dd></div>
          @if (preparation.marginEuros !== null) {
            <div><dt>{{ 'ai.negotiation.margin' | translate }}</dt>
              <dd>{{ preparation.marginEuros | number:'1.0-0' }} € ({{ preparation.marginPercent }} %)</dd></div>
          }
          @if (preparation.marketMedian) {
            <div><dt>{{ 'ai.negotiation.market' | translate }}</dt><dd>{{ preparation.marketMedian | number:'1.0-0' }} €</dd></div>
          }
        </dl>
        @if (preparation.strategy) {
          <p class="strategy">{{ preparation.strategy }}</p>
        }
        @if (preparation.arguments.length) {
          <h3>{{ 'ai.negotiation.arguments' | translate }}</h3>
          <ul>
            @for (argument of preparation.arguments; track $index) {
              <li>{{ argument }}</li>
            }
          </ul>
        }
        @if (preparation.counterOffer > 0) {
          <div class="handoff-actions">
            <button mat-stroked-button type="button" (click)="applyCounterOffer()" [disabled]="applyingRate || rateApplied" data-ai-negotiation-apply-rate>
              <mat-icon>{{ rateApplied ? 'check' : 'euro' }}</mat-icon>
              {{ (rateApplied ? 'ai.negotiation.rateAppliedLabel' : 'ai.negotiation.setAskedRate') | translate:{ rate: (preparation.counterOffer | number:'1.0-0') } }}
            </button>
            <button mat-stroked-button type="button" (click)="draftCounterOffer()" data-ai-negotiation-draft>
              <mat-icon>mail</mat-icon>{{ 'ai.negotiation.draftCounter' | translate }}
            </button>
          </div>
        }
        <p class="disclaimer">{{ 'ai.disclaimer' | translate }}</p>
      } @else if (errorKey) {
        <p class="error" role="alert">{{ errorKey | translate }}</p>
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button type="button" (click)="close()">{{ 'common.close' | translate }}</button>
      @if (preparation) {
        <button mat-button type="button" (click)="copy()" data-ai-negotiation-copy>
          <mat-icon>content_copy</mat-icon>{{ 'common.copy' | translate }}
        </button>
        <button mat-stroked-button type="button" (click)="keepAsNote()" [disabled]="keeping" data-ai-negotiation-note>
          {{ 'ai.negotiation.keep' | translate }}
        </button>
      }
      <button mat-stroked-button type="button" (click)="prepare()" [disabled]="preparing">{{ 'ai.negotiation.again' | translate }}</button>
    </mat-dialog-actions>
  `,
  styles: [`
    .busy { display: flex; justify-content: center; padding: 24px; }
    .figures { display: grid; grid-template-columns: repeat(auto-fit, minmax(140px, 1fr)); gap: 12px; margin: 0 0 12px; }
    .figures div { padding: 8px 12px; border: 1px solid var(--app-border); border-radius: var(--app-radius-md); background: var(--app-subtle); }
    dt { color: var(--app-text-muted); font-size: .8125rem; }
    dd { margin: 2px 0 0; font-size: 1.25rem; font-weight: 500; font-variant-numeric: tabular-nums; }
    h3 { margin: 12px 0 4px; font-size: 1rem; }
    ul { margin: 0 0 12px; padding-left: 20px; }
    .strategy { margin: 0 0 8px; }
    .handoff-actions { display: flex; flex-wrap: wrap; gap: 8px; margin: 0 0 12px; }
    .disclaimer { margin: 0; color: var(--app-text-muted); font-size: .8125rem; }
    .error { color: var(--app-danger); }
  `],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class AiNegotiationDialogComponent implements OnInit {
  private readonly data = inject<AiNegotiationDialogData>(MAT_DIALOG_DATA);
  private readonly ai = inject(AiService);
  private readonly translate = inject(TranslateService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly injector = inject(Injector);
  private readonly destroyRef = inject(DestroyRef);
  private readonly dialogRef = inject<MatDialogRef<AiNegotiationDialogComponent, boolean>>(MatDialogRef, { optional: true });

  preparation: AiNegotiation | null = null;
  preparing = false;
  keeping = false;
  applyingRate = false;
  rateApplied = false;
  errorKey: string | null = null;

  constructor() {
    askBeforeClosing(this.dialogRef, () => false, () => this.rateApplied);
  }

  private optionalService<T>(token: ProviderToken<T>): T | null {
    try {
      return this.injector.get(token);
    } catch {
      return null;
    }
  }

  ngOnInit(): void {
    this.prepare();
  }

  prepare(): void {
    if (this.preparing) {
      return;
    }
    this.preparing = true;
    this.errorKey = null;
    this.ai.negotiation(this.data.projectId, documentLanguage(this.translate)).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: preparation => {
        this.preparing = false;
        this.preparation = preparation;
        this.rateApplied = false;
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.preparing = false;
        this.preparation = null;
        this.errorKey = aiErrorKey(error);
        this.changes.markForCheck();
      }
    });
  }

  private formatNegotiation(prep: AiNegotiation): string {
    return [
      `## ${this.translate.instant('ai.negotiation.title')}`,
      `- ${this.translate.instant('ai.negotiation.counter')}: ${prep.counterOffer} €`,
      `- ${this.translate.instant('ai.negotiation.walkAway')}: ${prep.walkAway} €`,
      ...(prep.strategy ? [prep.strategy] : []),
      ...(prep.arguments.length ? [`### ${this.translate.instant('ai.negotiation.arguments')}\n${prep.arguments.map(a => `- ${a}`).join('\n')}`] : [])
    ].join('\n\n');
  }

  copy(): void {
    const copier = this.optionalService(CopyService);
    if (this.preparation && copier) {
      copier.copy(this.formatNegotiation(this.preparation), 'ai.negotiation.copied');
    }
  }

  keepAsNote(): void {
    const projects = this.optionalService(ProjectService);
    const notifications = this.optionalService(NotificationService);
    if (!this.preparation || !projects || this.keeping) {
      return;
    }
    this.keeping = true;
    projects.addProjectNote(this.data.projectId, this.formatNegotiation(this.preparation)).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.keeping = false;
        notifications?.success('ai.negotiation.kept');
        this.changes.markForCheck();
      },
      error: () => {
        this.keeping = false;
        notifications?.error('ai.negotiation.keepError');
        this.changes.markForCheck();
      }
    });
  }

  applyCounterOffer(): void {
    const projects = this.optionalService(ProjectService);
    const notifications = this.optionalService(NotificationService);
    const rate = this.preparation?.counterOffer ?? 0;
    if (!projects || rate <= 0 || this.applyingRate || this.rateApplied) {
      return;
    }
    this.applyingRate = true;
    projects.getById(this.data.projectId).pipe(
      switchMap(project => projects.update(this.data.projectId, { ...project, askedDailyRate: rate })),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: () => {
        this.applyingRate = false;
        this.rateApplied = true;
        notifications?.success('ai.negotiation.rateApplied', undefined, { rate });
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.applyingRate = false;
        notifications?.error(error.status === 409 ? 'errors.recordChangedMeanwhile' : 'ai.negotiation.rateApplyError');
        this.changes.markForCheck();
      }
    });
  }

  draftCounterOffer(): void {
    const dialog = this.optionalService(MatDialog);
    const prep = this.preparation;
    if (!dialog || !prep) {
      return;
    }
    const subject = this.translate.instant('ai.negotiation.counterEmailSubject', { rate: prep.counterOffer });
    const bullets = prep.arguments.map(arg => `- ${arg}`).join('\n');
    const body = this.translate.instant('ai.negotiation.counterEmailBody', {
      rate: prep.counterOffer,
      arguments: bullets
    });
    const open = (project: Partial<ProjectDto>): void => {
      dialog.open(ProjectEmailDialogComponent, {
        width: '640px',
        maxWidth: '95vw',
        autoFocus: 'first-tabbable',
        data: { ...project, draft: { subject, body } }
      });
    };
    const projects = this.optionalService(ProjectService);
    if (projects) {
      projects.getById(this.data.projectId).pipe(
        catchError(() => of({ id: this.data.projectId } as Partial<ProjectDto>)),
        takeUntilDestroyed(this.destroyRef)
      ).subscribe(project => open(project));
    } else {
      open({ id: this.data.projectId });
    }
  }

  close(): void {
    this.dialogRef?.close(this.rateApplied);
  }
}
