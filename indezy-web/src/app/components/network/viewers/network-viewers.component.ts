import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe } from '@angular/common';
import { RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSlideToggleChange, MatSlideToggleModule } from '@angular/material/slide-toggle';
import { TranslateModule } from '@ngx-translate/core';

import { PageViews } from '../../../models';
import { NetworkService } from '../../../services/network/network.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { MemberAvatarComponent } from '../avatar/member-avatar.component';
import { TimeAgoPipe } from '../time-ago/time-ago.pipe';

/**
 * **Who viewed my page**, a tab of the reader's own page: how many members opened it in the last 90 days and how often
 * this week, those named (the latest first, paginated past 50) and how many browsed privately; **Browse privately** hides
 * the reader's own visits, and with them the names of their viewers.
 */
@Component({
  selector: 'app-network-viewers',
  imports: [DatePipe, RouterLink, MatButtonModule, MatIconModule, MatProgressSpinnerModule, MatSlideToggleModule, TranslateModule, MemberAvatarComponent, TimeAgoPipe],
  templateUrl: './network-viewers.component.html',
  styleUrls: ['./network-viewers.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class NetworkViewersComponent implements OnInit {
  private readonly network = inject(NetworkService);
  private readonly notifications = inject(NotificationService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);

  views: PageViews | null = null;
  loading = true;
  loadingMore = false;
  saving = false;

  private loadSub?: import('rxjs').Subscription;
  private loadMoreSub?: import('rxjs').Subscription;

  ngOnInit(): void {
    this.loadViews();
  }

  private loadViews(): void {
    this.loadSub?.unsubscribe();
    this.loadMoreSub?.unsubscribe();
    this.loadingMore = false;
    this.loadSub = this.network.pageViews().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: views => {
        this.views = views;
        this.loading = false;
        this.changes.markForCheck();
      },
      error: () => {
        this.loading = false;
        this.notifications.error('network.viewers.loadError');
        this.changes.markForCheck();
      }
    });
  }

  loadMore(): void {
    if (!this.views?.more || this.loadingMore) {
      return;
    }
    const nextPage = (this.views.page ?? 0) + 1;
    this.loadingMore = true;
    this.loadMoreSub?.unsubscribe();
    this.loadMoreSub = this.network.pageViews(false, nextPage).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: page => {
        this.views = {
          ...page,
          named: [...(this.views?.named ?? []), ...page.named]
        };
        this.loadingMore = false;
        this.changes.markForCheck();
      },
      error: () => {
        this.loadingMore = false;
        this.notifications.error('network.viewers.loadError');
        this.changes.markForCheck();
      }
    });
  }

  setPrivate(change: MatSlideToggleChange): void {
    if (this.saving) {
      return;
    }
    this.saving = true;
    const version = this.network.resolveMemberVersion
      ? this.network.resolveMemberVersion(this.views?.version)
      : this.views?.version;
    const req$ = version !== undefined
      ? this.network.setPrivateViewing(change.checked, version)
      : this.network.setPrivateViewing(change.checked);
    req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: views => {
        this.views = views;
        this.saving = false;
        this.changes.markForCheck();
      },
      error: (error: unknown) => {
        change.source.checked = !change.checked;
        this.saving = false;
        if (error instanceof HttpErrorResponse && error.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.loadViews();
        } else {
          this.notifications.error('network.viewers.saveError');
        }
        this.changes.markForCheck();
      }
    });
  }
}
