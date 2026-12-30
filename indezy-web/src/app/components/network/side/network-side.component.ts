import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, EventEmitter, Input, OnChanges, OnInit, Output, inject } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { TranslateModule, TranslateService } from '@ngx-translate/core';

import { MemberSuggestion, TrendingTag } from '../../../models';
import { NetworkService } from '../../../services/network/network.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { MemberAvatarComponent } from '../avatar/member-avatar.component';
import { suggestionReason } from './suggestion-reason';

/** How many members to follow the column shows. */
const SUGGESTED = 4;
/** How many trending tags it shows. */
const TRENDING = 5;

/**
 * The right column of the network's pages but the feed (a member's page, the notifications, the search), as on
 * LinkedIn: members to follow, each with its reason and **Follow**, and the tags trending this week; each card left out
 * while empty. A member already on the page (`exclude`) is not suggested.
 */
@Component({
  selector: 'app-network-side',
  imports: [RouterLink, MatButtonModule, TranslateModule, MemberAvatarComponent],
  templateUrl: './network-side.component.html',
  styleUrls: ['./network-side.component.scss', '../feed/network-feed-side.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class NetworkSideComponent implements OnInit, OnChanges {
  private readonly network = inject(NetworkService);
  private readonly notifications = inject(NotificationService);
  private readonly translate = inject(TranslateService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);

  /** The handle of the member whose page this is, kept out of the suggestions. */
  @Input() exclude: string | null = null;
  /** A member followed from the column. */
  @Output() readonly followed = new EventEmitter<string>();

  private allSuggestions: MemberSuggestion[] = [];
  private readonly followingHandles = new Set<string>();
  suggestions: MemberSuggestion[] = [];
  trending: TrendingTag[] = [];

  ngOnInit(): void {
    // Cards beside the page: when one cannot be read, it is left out without a word.
    this.network.suggestions(true).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: suggestions => {
        this.allSuggestions = suggestions;
        this.filterSuggestions();
        this.changes.markForCheck();
      },
      error: () => {
        this.allSuggestions = [];
        this.suggestions = [];
        this.changes.markForCheck();
      }
    });
    this.network.trendingTags(true).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: trending => {
        this.trending = trending.slice(0, TRENDING);
        this.changes.markForCheck();
      },
      error: () => {
        this.trending = [];
        this.changes.markForCheck();
      }
    });
  }

  ngOnChanges(): void {
    this.filterSuggestions();
  }

  private filterSuggestions(): void {
    this.suggestions = this.allSuggestions
      .filter(item => item.card.handle !== this.exclude)
      .slice(0, SUGGESTED);
  }

  reason(suggestion: MemberSuggestion): string {
    return suggestionReason(this.translate, suggestion);
  }

  /** Follows a suggested member, who leaves the card. */
  follow(suggestion: MemberSuggestion): void {
    const handle = suggestion.card.handle;
    if (this.followingHandles.has(handle)) {
      return;
    }
    this.followingHandles.add(handle);
    this.network.follow(handle).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.followingHandles.delete(handle);
        this.allSuggestions = this.allSuggestions.filter(item => item.card.handle !== handle);
        this.filterSuggestions();
        this.followed.emit(handle);
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.followingHandles.delete(handle);
        this.notifications.error(error.status === 429 ? 'network.page.tooManyFollows' : 'network.page.followError');
        this.changes.markForCheck();
      }
    });
  }
}
