import { DecimalPipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, DestroyRef, Input, OnChanges, SimpleChanges, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { TranslateModule } from '@ngx-translate/core';
import { MilestoneSummary, ProjectMilestone, TimeTrackingSummary } from '../../../models';
import { ForfaitTrackingService } from '../../../services/forfait-tracking/forfait-tracking.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';

@Component({
  selector: 'app-forfait-tracking-card',
  standalone: true,
  imports: [
    DecimalPipe, FormsModule, RouterLink, MatButtonModule, MatCardModule, MatFormFieldModule,
    MatIconModule, MatInputModule, MatProgressBarModule, TranslateModule
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mat-card class="info-card forfait-card" data-forfait-tracking-card>
      <mat-card-header>
        <mat-card-title>
          <mat-icon aria-hidden="true">flag</mat-icon>
          {{ 'forfaitTracking.milestonesTitle' | translate }}
        </mat-card-title>
      </mat-card-header>
      <mat-card-content>
        @if (milestones(); as ms) {
          <div class="ft-progress">
            <div class="ft-progress-meta">
              <span>{{ 'forfaitTracking.invoicedProgress' | translate:{ invoiced: (ms.invoicedHt | number:'1.0-0'), budget: (ms.fixedBudget | number:'1.0-0') } }}</span>
              <strong>{{ invoicedPct(ms) | number:'1.0-0' }} %</strong>
            </div>
            <mat-progress-bar mode="determinate" [value]="invoicedPct(ms)" [attr.aria-label]="'forfaitTracking.milestonesTitle' | translate"></mat-progress-bar>
          </div>

          <div class="ft-form">
            <mat-form-field appearance="outline">
              <mat-label>{{ 'forfaitTracking.milestoneName' | translate }}</mat-label>
              <input matInput autocomplete="off" maxlength="200" [ngModel]="msTitle()" (ngModelChange)="msTitle.set($event)" data-ft-ms-title>
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>{{ 'forfaitTracking.percentage' | translate }}</mat-label>
              <input matInput type="number" min="1" max="100" [ngModel]="msPct()" (ngModelChange)="msPct.set($event)" data-ft-ms-pct>
              <span matTextSuffix>%</span>
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>{{ 'forfaitTracking.dueDate' | translate }}</mat-label>
              <input matInput type="date" [ngModel]="msDue()" (ngModelChange)="msDue.set($event)">
            </mat-form-field>
            <button mat-raised-button color="primary" type="button" [disabled]="busy() || !msTitle().trim() || !msPct()"
              (click)="addMilestone()" data-ft-ms-add>
              <mat-icon>add</mat-icon>{{ 'forfaitTracking.addMilestone' | translate }}
            </button>
          </div>

          @if (ms.milestones.length === 0) {
            <p class="ft-empty">{{ 'forfaitTracking.noMilestones' | translate }}</p>
          } @else {
            <ul class="ft-list">
              @for (m of ms.milestones; track m.id) {
                <li class="ft-item">
                  <div>
                    <strong>{{ m.title }}</strong>
                    <span class="ft-meta">
                      {{ 'forfaitTracking.amountHt' | translate:{ amount: (m.amountHt | number:'1.2-2') } }}
                      @if (m.percentage) { ({{ m.percentage | number:'1.0-1' }} %) }
                      @if (m.dueDate) { · {{ m.dueDate }} }
                      · <span class="ft-status">{{ 'forfaitTracking.statuses.' + m.status | translate }}</span>
                    </span>
                  </div>
                  <div class="ft-actions">
                    @if (!m.invoiceId) {
                      <button mat-stroked-button color="primary" type="button" [disabled]="busy()" (click)="draftInvoice(m)" data-ft-draft-invoice>
                        <mat-icon>receipt_long</mat-icon>{{ 'forfaitTracking.draftInvoice' | translate }}
                      </button>
                      <button mat-icon-button type="button" [disabled]="busy()" (click)="deleteMilestone(m)" [attr.aria-label]="'common.delete' | translate">
                        <mat-icon>delete_outline</mat-icon>
                      </button>
                    } @else {
                      <a mat-button routerLink="/invoices">
                        <mat-icon>open_in_new</mat-icon>{{ 'forfaitTracking.viewInvoice' | translate }}
                      </a>
                    }
                  </div>
                </li>
              }
            </ul>
          }
        }

        <hr class="ft-sep">

        <h3 class="ft-subhead">
          <mat-icon aria-hidden="true">speed</mat-icon>
          {{ 'forfaitTracking.effectiveTjmTitle' | translate }}
        </h3>
        @if (time(); as t) {
          <div class="ft-gauge" [class]="'ft-gauge ' + t.health.toLowerCase()" data-ft-gauge>
            <div>
              <span class="ft-gauge-label">{{ 'forfaitTracking.effectiveTjm' | translate }}</span>
              <strong class="ft-gauge-val">
                @if (t.effectiveDailyRate !== null) {
                  {{ t.effectiveDailyRate | number:'1.0-0' }} {{ 'common.eurPerDay' | translate }}
                } @else {
                  —
                }
              </strong>
            </div>
            <div>
              <span class="ft-gauge-label">{{ 'forfaitTracking.loggedDays' | translate }}</span>
              <strong>{{ t.totalLoggedDays | number:'1.0-2' }} {{ 'forfaitTracking.dayShort' | translate }}</strong>
            </div>
            @if (t.targetDailyRate) {
              <div>
                <span class="ft-gauge-label">{{ 'forfaitTracking.targetTjm' | translate }}</span>
                <strong>{{ t.targetDailyRate | number:'1.0-0' }} {{ 'common.eurPerDay' | translate }}</strong>
              </div>
            }
          </div>
          <div class="ft-quick-log">
            <button mat-stroked-button type="button" [disabled]="busy()" (click)="quickLog(0.5)" data-ft-log-half>{{ 'forfaitTracking.quickLogHalf' | translate }}</button>
            <button mat-stroked-button color="primary" type="button" [disabled]="busy()" (click)="quickLog(1)" data-ft-log-full>{{ 'forfaitTracking.quickLogFull' | translate }}</button>
          </div>
          @if (t.entries.length > 0) {
            <ul class="ft-time-list">
              @for (e of t.entries.slice(0, 8); track e.id) {
                <li>
                  <span>{{ e.workedOn }} · <strong>{{ e.days | number:'1.0-2' }} {{ 'forfaitTracking.dayShort' | translate }}</strong> {{ e.note ? '— ' + e.note : '' }}</span>
                  <button mat-icon-button type="button" [disabled]="busy()" (click)="deleteTime(e.id)" [attr.aria-label]="'common.delete' | translate">
                    <mat-icon>delete_outline</mat-icon>
                  </button>
                </li>
              }
            </ul>
          }
        }
      </mat-card-content>
    </mat-card>
  `,
  styles: `
    .ft-progress { margin-bottom: 12px; }
    .ft-progress-meta { display: flex; justify-content: space-between; font-size: .875rem; margin-bottom: 6px; }
    .ft-form { display: grid; grid-template-columns: repeat(auto-fit, minmax(140px, 1fr)); gap: 8px; align-items: center; margin-bottom: 12px; }
    .ft-list, .ft-time-list { list-style: none; padding: 0; margin: 0; display: flex; flex-direction: column; gap: 8px; }
    .ft-item { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px;
      padding: 8px 10px; border: 1px solid var(--app-border); border-radius: 8px; }
    .ft-meta { display: block; font-size: .8125rem; color: var(--app-text-muted); }
    .ft-status { font-weight: 600; }
    .ft-actions { display: flex; align-items: center; gap: 4px; }
    .ft-empty { color: var(--app-text-muted); font-size: .875rem; margin: 4px 0; }
    .ft-sep { border: 0; border-top: 1px solid var(--app-border); margin: 16px 0; }
    .ft-subhead { display: flex; align-items: center; gap: 6px; margin: 0 0 10px; font-size: 1rem; }
    .ft-gauge { display: flex; flex-wrap: wrap; gap: 16px; padding: 10px 14px; border-radius: 8px;
      background: var(--app-subtle); border: 1px solid var(--app-border); margin-bottom: 10px; }
    .ft-gauge.healthy { border-left: 4px solid #2e7d32; }
    .ft-gauge.watch { border-left: 4px solid #ed6c02; }
    .ft-gauge.danger { border-left: 4px solid #d32f2f; }
    .ft-gauge-label { display: block; font-size: .75rem; color: var(--app-text-muted); }
    .ft-gauge-val { font-size: 1.125rem; }
    .ft-quick-log { display: flex; gap: 8px; margin-bottom: 10px; }
    .ft-time-list li { display: flex; align-items: center; justify-content: space-between; font-size: .875rem; padding: 2px 0; }
  `
})
export class ForfaitTrackingCardComponent implements OnChanges {
  @Input({ required: true }) projectId!: number;

  private readonly service = inject(ForfaitTrackingService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly destroyRef = inject(DestroyRef);
  private msSub: Subscription | null = null;
  private timeSub: Subscription | null = null;

  readonly busy = signal(false);
  readonly milestones = signal<MilestoneSummary | null>(null);
  readonly time = signal<TimeTrackingSummary | null>(null);
  readonly msTitle = signal('');
  readonly msPct = signal<number | null>(30);
  readonly msDue = signal('');

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['projectId']) {
      this.milestones.set(null);
      this.time.set(null);
      this.msSub?.unsubscribe();
      this.timeSub?.unsubscribe();
      if (this.projectId) {
        this.load();
      }
    }
  }

  load(): void {
    const id = this.projectId;
    this.msSub?.unsubscribe();
    this.timeSub?.unsubscribe();
    this.msSub = this.service.listMilestones(id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: s => { if (this.projectId === id) { this.milestones.set(s); } },
      error: () => { if (this.projectId === id) { this.milestones.set(null); } }
    });
    this.timeSub = this.service.listTimeEntries(id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: s => { if (this.projectId === id) { this.time.set(s); } },
      error: () => { if (this.projectId === id) { this.time.set(null); } }
    });
  }

  invoicedPct(ms: MilestoneSummary): number {
    if (!ms.fixedBudget || ms.fixedBudget <= 0) { return 0; }
    return Math.min(100, (ms.invoicedHt / ms.fixedBudget) * 100);
  }

  addMilestone(): void {
    const title = this.msTitle().trim();
    const pct = this.msPct();
    if (this.busy() || !title || !pct || pct <= 0 || pct > 100) { return; }
    this.busy.set(true);
    this.service.createMilestone(this.projectId, { title, percentage: pct, dueDate: this.msDue() || null })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: () => {
          this.busy.set(false);
          this.msTitle.set('');
          this.notifications.success('forfaitTracking.milestoneAdded');
          this.load();
        },
        error: () => {
          this.busy.set(false);
          this.notifications.error('forfaitTracking.milestoneError');
        }
      });
  }

  deleteMilestone(m: ProjectMilestone): void {
    if (this.busy()) { return; }
    this.confirm.confirm({
      messageKey: 'forfaitTracking.deleteMilestoneConfirm',
      messageParams: { title: m.title },
      confirmKey: 'common.delete',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.busy()) { return; }
      this.busy.set(true);
      this.service.deleteMilestone(this.projectId, m.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.busy.set(false);
          this.load();
        },
        error: () => {
          this.busy.set(false);
          this.notifications.error('forfaitTracking.milestoneError');
        }
      });
    });
  }

  draftInvoice(m: ProjectMilestone): void {
    if (this.busy()) { return; }
    this.busy.set(true);
    const req$ = m.version !== undefined
      ? this.service.draftInvoice(this.projectId, m.id, m.version)
      : this.service.draftInvoice(this.projectId, m.id);
    req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.busy.set(false);
        this.notifications.success('forfaitTracking.invoiceDrafted');
        this.load();
      },
      error: (error: unknown) => {
        this.busy.set(false);
        if (error instanceof HttpErrorResponse && error.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.load();
          return;
        }
        this.notifications.error('forfaitTracking.invoiceError');
      }
    });
  }

  quickLog(days: number): void {
    if (this.busy()) { return; }
    const now = new Date();
    const today = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(now.getDate()).padStart(2, '0')}`;
    this.busy.set(true);
    this.service.addTimeEntry(this.projectId, today, days).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.busy.set(false);
        this.notifications.success('forfaitTracking.timeLogged');
        this.load();
      },
      error: () => {
        this.busy.set(false);
        this.notifications.error('forfaitTracking.timeError');
      }
    });
  }

  deleteTime(entryId: number): void {
    if (this.busy()) { return; }
    this.confirm.confirm({
      messageKey: 'forfaitTracking.deleteTimeConfirm',
      confirmKey: 'common.delete',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.busy()) { return; }
      this.busy.set(true);
      this.service.deleteTimeEntry(this.projectId, entryId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.busy.set(false);
          this.load();
        },
        error: () => {
          this.busy.set(false);
          this.notifications.error('forfaitTracking.timeError');
        }
      });
    });
  }
}
