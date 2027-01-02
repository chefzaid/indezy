import { ChangeDetectionStrategy, Component, OnDestroy, OnInit, inject } from '@angular/core';
import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule } from '@ngx-translate/core';
import { Observable, Subject, Subscription, of, switchMap, takeUntil } from 'rxjs';

import { HeldItem, HeldReview, ModerationQueue, NetworkReport, ReportOutcome, ReportParty, ReportsDashboard, SanctionedMember } from '../../models';
import { AdminService } from '../../services/admin/admin.service';
import { NotificationService } from '../../services/notification/notification.service';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';
import { ConfirmDialogService } from '../../shared/services/confirm-dialog.service';
import { countKey } from '../../shared/utils/count-key';

/** The days a suspension lasts unless the moderator says otherwise. */
export const DEFAULT_SUSPENSION_DAYS = 7;

/**
 * The moderation queue of the member network: the open reports, the oldest first, each decided with a note for the
 * audit trail (dismiss, warn, remove, suspend, ban), the decision falling on every open report of the same target; the
 * posts and comments the spam score held, to publish or reject; then the latest decisions.
 */
@Component({
  selector: 'app-admin-moderation',
  imports: [DatePipe, MatButtonModule, MatCardModule, MatFormFieldModule, MatIconModule, MatInputModule, MatProgressSpinnerModule, LoadFailedComponent, TranslateModule],
  templateUrl: './admin-moderation.component.html',
  styleUrls: ['./admin-moderation.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class AdminModerationComponent implements OnInit, OnDestroy {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;

  private readonly admin = inject(AdminService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly destroy$ = new Subject<void>();
  private reportsSub?: Subscription;
  private dashboardSub?: Subscription;
  private sanctionedSub?: Subscription;

  queue: ModerationQueue | null = null;
  loading = true;
  loadFailed = false;
  /** The note and the days of suspension typed for each open report. */
  readonly notes: Record<number, string> = {};
  readonly days: Record<number, number> = {};
  deciding: number | null = null;
  releasing: number | null = null;

  dashboard: ReportsDashboard | null = null;
  sanctioned: SanctionedMember[] = [];
  lifting: number | null = null;

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.loading = true;
    this.loadFailed = false;
    this.reportsSub?.unsubscribe();
    this.reportsSub = this.admin.reports().pipe(takeUntil(this.destroy$)).subscribe({
      next: queue => {
        this.queue = queue;
        this.loading = false;
        this.loadFailed = false;
      },
      error: () => {
        this.loading = false;
        this.loadFailed = true;
        this.notifications.error('admin.loadError');
      }
    });
    // The dashboard and sanctioned list are loaded beside the queue.
    this.dashboardSub?.unsubscribe();
    this.dashboardSub = this.admin.reportsDashboard().pipe(takeUntil(this.destroy$)).subscribe({
      next: dashboard => this.dashboard = dashboard,
      error: () => undefined
    });
    if (typeof this.admin.sanctioned === 'function') {
      this.sanctionedSub?.unsubscribe();
      this.sanctionedSub = this.admin.sanctioned().pipe(takeUntil(this.destroy$)).subscribe({
        next: list => this.sanctioned = list,
        error: () => undefined
      });
    }
  }

  liftSanction(member: SanctionedMember): void {
    if (this.lifting !== null) {
      return;
    }
    const label = member.handle ? `@${member.handle}` : (member.name ?? `#${member.accountId}`);
    this.confirm.confirm({
      messageKey: 'admin.moderation.liftSanctionConfirm',
      messageParams: { who: label },
      confirmKey: member.banned ? 'admin.moderation.unban' : 'admin.moderation.liftSuspension'
    }).pipe(
      switchMap(confirmed => {
        if (!confirmed || this.lifting !== null) {
          return of(null);
        }
        this.lifting = member.accountId;
        return member.version !== undefined
          ? this.admin.liftSanction(member.accountId, member.version)
          : this.admin.liftSanction(member.accountId);
      }),
      takeUntil(this.destroy$)
    ).subscribe({
      next: list => {
        this.lifting = null;
        if (list) {
          this.sanctioned = list;
          this.notifications.success('admin.moderation.sanctionLifted');
        }
      },
      error: (error: HttpErrorResponse) => {
        this.lifting = null;
        if (error?.status === 409) {
          this.notifications.error('admin.moderation.stale');
          this.load();
        } else {
          this.notifications.error('admin.saveError');
        }
      }
    });
  }

  /** The entries of a count map, the largest first. */
  counts(map: Partial<Record<string, number>>): { key: string; count: number }[] {
    return Object.entries(map).map(([key, count]) => ({ key, count: count ?? 0 })).sort((a, b) => b.count - a.count);
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  /** The outcomes open to the report: a member is suspended or banned, never removed. */
  outcomes(report: NetworkReport): ReportOutcome[] {
    return report.targetType === 'MEMBER' ? ['DISMISSED', 'WARNED', 'SUSPENDED', 'BANNED'] :
      ['DISMISSED', 'WARNED', 'REMOVED', 'SUSPENDED', 'BANNED'];
  }

  /** The handle, else the name, else the account id of someone gone. */
  who(party: ReportParty | null): string {
    if (!party) {
      return '';
    }
    return party.handle ? `@${party.handle}` : party.name ?? `#${party.accountId}`;
  }

  setNote(report: NetworkReport, value: string): void {
    this.notes[report.id] = value;
  }

  setDays(report: NetworkReport, value: string): void {
    this.days[report.id] = Number(value);
  }

  daysOf(report: NetworkReport): number {
    return this.days[report.id] ?? DEFAULT_SUSPENSION_DAYS;
  }

  /** Decides the report; a ban once confirmed. */
  decide(report: NetworkReport, outcome: ReportOutcome): void {
    if (this.deciding !== null) {
      return;
    }
    const days = this.daysOf(report);
    if (outcome === 'SUSPENDED' && !(Number.isInteger(days) && days >= 1 && days <= 90)) {
      this.notifications.error('admin.moderation.daysInvalid');
      return;
    }
    const confirmed: Observable<boolean> = outcome === 'BANNED' ? this.confirm.confirm({ messageKey: 'admin.moderation.banConfirm',
      messageParams: { who: this.who(report.target) }, confirmKey: 'admin.moderation.outcomes.BANNED', danger: true }) : of(true);
    confirmed.pipe(
      switchMap(yes => {
        if (!yes) {
          return of(null);
        }
        this.deciding = report.id;
        const note = this.notes[report.id]?.trim() || null;
        const suspensionDays = outcome === 'SUSPENDED' ? days : null;
        return report.version !== undefined
          ? this.admin.decide(report.id, outcome, note, suspensionDays, report.version)
          : this.admin.decide(report.id, outcome, note, suspensionDays);
      }),
      takeUntil(this.destroy$)
    ).subscribe({
      next: queue => {
        this.deciding = null;
        if (queue) {
          this.queue = queue;
          this.notifications.success('admin.moderation.decided');
        }
      },
      error: (error: HttpErrorResponse) => {
        this.deciding = null;
        if (error?.status === 409) {
          this.notifications.error('admin.moderation.stale');
          this.load();
        } else {
          this.notifications.error('admin.saveError');
        }
      }
    });
  }

  /** Publishes a held post or comment as its author's, or rejects it, telling the author. */
  release(item: HeldItem, publish: boolean): void {
    if (this.releasing !== null) {
      return;
    }
    this.releasing = item.id;
    const req$ = item.version !== undefined
      ? this.admin.release(item.id, publish, item.version)
      : this.admin.release(item.id, publish);
    req$.pipe(takeUntil(this.destroy$)).subscribe({
      next: queue => {
        this.releasing = null;
        this.queue = queue;
        this.notifications.success(publish ? 'admin.moderation.released' : 'admin.moderation.rejected');
      },
      error: (error: HttpErrorResponse) => {
        this.releasing = null;
        if (error?.status === 409) {
          this.notifications.error('admin.moderation.stale');
          this.load();
        } else {
          this.notifications.error('admin.saveError');
        }
      }
    });
  }

  /** The text a held review is published with: the one the moderator edited out, else its own. */
  readonly reviewTexts: Record<number, string> = {};
  readonly reviewSections: Record<number, { pros?: string; cons?: string; advice?: string }> = {};
  releasingReview: number | null = null;

  reviewText(item: HeldReview): string {
    return this.reviewTexts[item.id] ?? item.text;
  }

  editReview(item: HeldReview, text: string): void {
    this.reviewTexts[item.id] = text;
  }

  reviewSection(item: HeldReview, field: 'pros' | 'cons' | 'advice'): string {
    return this.reviewSections[item.id]?.[field] ?? item[field] ?? '';
  }

  editReviewSection(item: HeldReview, field: 'pros' | 'cons' | 'advice', value: string): void {
    this.reviewSections[item.id] = { ...(this.reviewSections[item.id] ?? {}), [field]: value };
  }

  /** Publishes a held review, edited out or not, or rejects it, telling the author. */
  releaseReview(item: HeldReview, publish: boolean): void {
    if (this.releasingReview !== null) {
      return;
    }
    this.releasingReview = item.id;
    const edited = this.reviewTexts[item.id];
    const text = publish && edited !== undefined && edited.trim() !== item.text ? edited.trim() : null;
    const sec = this.reviewSections[item.id];
    const sections = publish && sec ? {
      pros: sec.pros !== undefined ? sec.pros.trim() : null,
      cons: sec.cons !== undefined ? sec.cons.trim() : null,
      advice: sec.advice !== undefined ? sec.advice.trim() : null
    } : undefined;
    const req$ = item.version !== undefined
      ? this.admin.releaseReview(item.id, publish, text, sections, item.version)
      : sections
        ? this.admin.releaseReview(item.id, publish, text, sections)
        : this.admin.releaseReview(item.id, publish, text);
    req$.pipe(takeUntil(this.destroy$)).subscribe({
      next: queue => {
        this.releasingReview = null;
        this.queue = queue;
        this.notifications.success(publish ? 'admin.moderation.released' : 'admin.moderation.rejected');
      },
      error: (error: HttpErrorResponse) => {
        this.releasingReview = null;
        if (error?.status === 404 || error?.status === 409) {
          this.notifications.error('admin.moderation.stale');
          this.load();
        } else {
          this.notifications.error('admin.saveError');
        }
      }
    });
  }
}
