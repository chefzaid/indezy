import { AfterViewInit, ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, ElementRef, EventEmitter, Input, OnDestroy, Output, ViewChild, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatIconModule } from '@angular/material/icon';
import { MatDialog } from '@angular/material/dialog';
import { MatMenuModule } from '@angular/material/menu';
import { MatTooltipModule } from '@angular/material/tooltip';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { MentionsDirective } from '../mentions/mentions.directive';

import { NetworkPost, NetworkPostVersion, Poll, PostDetails, PostLiker, PostStats, Reaction } from '../../../models';
import { PostImpressionsService } from '../../../services/network/post-impressions.service';
import { SendPostDialogComponent } from '../send-post/send-post-dialog.component';
import { ReactionButtonComponent } from './reaction-button.component';
import { NetworkService } from '../../../services/network/network.service';
import { ReportDialogComponent } from '../report-dialog/report-dialog.component';
import { ConfidentialityGuardService } from '../confidentiality/confidentiality-guard.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { NetworkFilesComponent } from '../files/network-files.component';
import { PostCommentsComponent } from '../post-comments/post-comments.component';
import { MissionTakeComponent } from '../mission-take/mission-take.component';
import { MemberAvatarComponent } from '../avatar/member-avatar.component';
import { TimeAgoPipe } from '../time-ago/time-ago.pipe';
import { POST_KIND_ICONS, PostKindFieldsComponent } from '../post-kind/post-kind-fields.component';
import { Subscription, finalize } from 'rxjs';
import { countKey } from '../../../shared/utils/count-key';
import * as postActions from './post-card-actions.helper';
import * as postEngage from './post-card-poll-and-engagement.helper';

export { segments } from './post-card-actions.helper';
export type { PostSegment } from './post-card-actions.helper';

/** A post: its author (opening their page), when it was posted, its text with mentions and tags, and its own actions. */
@Component({
  selector: 'app-post-card',
  imports: [ReactionButtonComponent, MentionsDirective, MemberAvatarComponent, TimeAgoPipe, MissionTakeComponent, PostKindFieldsComponent, DatePipe, ReactiveFormsModule, RouterLink, MatButtonModule, MatFormFieldModule, MatIconModule, MatInputModule, MatMenuModule, MatTooltipModule,
    TranslateModule, PostCommentsComponent, NetworkFilesComponent],
  templateUrl: './post-card.component.html',
  styleUrls: ['./post-card.component.scss', './post-card-content.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class PostCardComponent implements AfterViewInit, OnDestroy {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;

  private readonly network = inject(NetworkService);
  private readonly confidentiality = inject(ConfidentialityGuardService);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly notifications = inject(NotificationService);
  private readonly translate = inject(TranslateService);
  private readonly impressions = inject(PostImpressionsService);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly cardChanges = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private observer?: IntersectionObserver;
  private likersSub?: Subscription;
  private versionsSub?: Subscription;
  private refreshSub?: Subscription;
  @ViewChild('editKindFields') editKindFields?: PostKindFieldsComponent;
  /** The post's analytics, for its author, once asked for. */
  insights: PostStats | null = null;
  loadingInsights = false;
  updatingPreview = false;

  @Input({ required: true }) post!: NetworkPost;
  /** Shown in For you: its menu offers **Not interested**. */
  @Input() dismissible = false;
  /** The reader is not interested in the post. */
  @Output() readonly dismissed = new EventEmitter<NetworkPost>();
  /** Shown in its community's own feed: the community it was posted in goes without saying. */
  @Input() inCommunity = false;
  /** Whether the post is the one its author pinned on their page (shown there with a badge). */
  @Input() pinned = false;
  /** The author pinned or unpinned the post. */
  @Output() readonly pinChanged = new EventEmitter<boolean>();
  /** The members who reacted to the post, once asked for. */
  likers: PostLiker[] | null = null;
  /** The icon of each kind of post, on its badge. */
  readonly kindIcons = POST_KIND_ICONS;
  isVoting = false;
  /** Whether the comments are open under the post. */
  showComments = false;

  /** Opens the comments at once, as a post's own page does. */
  @Input() set commentsOpen(open: boolean) {
    this.showComments = open;
  }
  /** The text being written while the author edits the post; none otherwise. */
  editing: FormControl<string> | null = null;
  /** The post's earlier texts, once asked for. */
  versions: NetworkPostVersion[] | null = null;

  get editable(): boolean { return postEngage.isPostEditableWithinWindow(this.post); }
  get hasEditableDetails(): boolean { return postEngage.hasEditablePostDetails(this.post); }
  get hasLink(): boolean { return postEngage.hasPostPreviewLink(this.post); }
  startEditing(): void { this.editing = new FormControl(this.post.text, { nonNullable: true, validators: [Validators.required, Validators.maxLength(3000)] }); }

  savingEdit = false;
  private bookmarking = false;
  togglingClosed = false;
  togglingRepostsOff = false;
  togglingPin = false;

  saveEdit(): void {
    const text = this.editing?.value.trim();
    if (!text || this.savingEdit) {
      return;
    }
    if (this.editKindFields && !this.editKindFields.valid) {
      return;
    }
    this.savingEdit = true;
    const details = this.hasEditableDetails && this.editKindFields ? this.editKindFields.facts() : undefined;
    const reviewText = postActions.buildPostReviewPayload(text, details ?? null);
    this.confidentiality.review(reviewText).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(choice => {
      if (!choice) {
        this.savingEdit = false;
        return;
      }
      if (choice.action === 'edit') {
        this.savingEdit = false;
        this.editing?.setValue(postActions.extractAnonymizedPostBody(text, choice.text));
        this.notifications.success('network.confidentiality.anonymized');
        return;
      }
      postEngage.requestEditPost(this.network, this.post, text, details)
        .pipe(finalize(() => this.savingEdit = false), takeUntilDestroyed(this.destroyRef))
        .subscribe({
          next: post => {
            this.post = post;
            this.editing = null;
            this.versions = null;
          },
          error: (error: HttpErrorResponse) => postEngage.handleEditPostError(error, this.notifications, () => this.refreshPost(true))
        });
    });
  }

  refreshPost(full = false): void {
    this.refreshSub?.unsubscribe();
    this.refreshSub = this.network.onePost(this.post.id, true).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: fresh => {
        this.post = postEngage.mergeRefreshedPost(this.post, fresh, full);
        if (full) {
          this.editing = null;
        }
        this.cardChanges.markForCheck();
      },
      error: () => undefined
    });
  }

  dismissPreview(): void {
    if (this.updatingPreview) {
      return;
    }
    postEngage.confirmDismissPreview(this.confirm).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.updatingPreview) {
        return;
      }
      this.updatingPreview = true;
      this.cardChanges.markForCheck();
      const req$ = this.post.version !== undefined
        ? this.network.dismissPreview(this.post.id, this.post.version)
        : this.network.dismissPreview(this.post.id);
      req$.pipe(
        finalize(() => { this.updatingPreview = false; this.cardChanges.markForCheck(); }),
        takeUntilDestroyed(this.destroyRef)
      ).subscribe({
        next: post => this.post = post,
        error: (error: HttpErrorResponse) => {
          if (error?.status === 409) {
            this.notifications.error('errors.recordChangedMeanwhile');
            this.refreshPost(true);
          } else {
            this.notifications.error('network.post.editError');
          }
        }
      });
    });
  }

  refreshPreview(): void {
    if (this.updatingPreview) {
      return;
    }
    this.updatingPreview = true;
    this.network.refreshPreview(this.post.id).pipe(finalize(() => this.updatingPreview = false), takeUntilDestroyed(this.destroyRef)).subscribe({
      next: post => this.post = post,
      error: () => this.notifications.error('network.post.editError')
    });
  }

  reactionEmoji(reaction?: Reaction): string { return postActions.postReactionEmoji(reaction); }

  /** Shows the post's earlier texts, or hides them. */
  toggleVersions(): void {
    if (this.versions) {
      this.versionsSub?.unsubscribe();
      this.versions = null;
      return;
    }
    this.versionsSub?.unsubscribe();
    this.versionsSub = this.network.postVersions(this.post.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: versions => this.versions = versions,
      error: () => this.notifications.error('network.post.editError')
    });
  }

  /** Closes the comments of the reader's own post, or opens them again. */
  toggleClosed(): void {
    if (this.togglingClosed) {
      return;
    }
    this.togglingClosed = true;
    const closed = !this.post.commentsClosed;
    const req$ = this.post.version !== undefined
      ? this.network.closeComments(this.post.id, closed, this.post.version)
      : this.network.closeComments(this.post.id, closed);
    req$.pipe(
      finalize(() => this.togglingClosed = false),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: () => {
        this.post = postEngage.applyPostCommentsClosedPatch(this.post, closed);
      },
      error: (error: HttpErrorResponse) => {
        if (error?.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.refreshPost(true);
        } else {
          this.notifications.error('network.post.commentError');
        }
      }
    });
  }

  /** Saves the post to the reader's private list, or takes it off. */
  toggleBookmark(): void {
    if (this.bookmarking) {
      return;
    }
    this.bookmarking = true;
    const before = this.post;
    this.post = { ...before, bookmarked: !before.bookmarked };
    this.network.bookmark(before.id, !before.bookmarked).pipe(finalize(() => this.bookmarking = false), takeUntilDestroyed(this.destroyRef)).subscribe({
      next: post => {
        this.post = post;
        this.unsaved.emit(post);
      },
      error: () => {
        this.post = before;
        this.notifications.error('network.post.likeError');
      }
    });
  }

  /** The post as the reader's reaction left it; the list of who reacted follows. */
  reacted(post: NetworkPost): void {
    this.post = post;
    if (this.likers) {
      this.showLikers();
    }
  }

  topReactions(): string[] { return postActions.topPostReactions(this.post); }

  /** Shows who likes the post, or hides the list. */
  showLikers(): void {
    this.likersSub?.unsubscribe();
    this.likersSub = this.network.likers(this.post.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: likers => this.likers = likers,
      error: () => this.notifications.error('network.post.likeError')
    });
  }
  /** Asked to delete the post, its author's own. */
  @Output() readonly deleted = new EventEmitter<NetworkPost>();
  /** Told once the reader saves the post or takes it off their list. */
  @Output() readonly unsaved = new EventEmitter<NetworkPost>();
  /** Told of the repost the reader just made of the post. */
  @Output() readonly reposted = new EventEmitter<NetworkPost>();
  /** The comment being written while the reader reposts the post; none otherwise. */
  reposting: FormControl<string> | null = null;
  /** A repost is on its way: a second click would post it twice. */
  sendingRepost = false;

  startReposting(): void {
    this.reposting = new FormControl('', { nonNullable: true, validators: [Validators.maxLength(3000)] });
  }

  /** Reposts the post with the comment written, if any (checked for confidentiality when non-empty). */
  repost(): void {
    if (this.sendingRepost) {
      return;
    }
    const comment = this.reposting?.value.trim() ?? '';
    if (!comment) {
      this.sendRepost('');
      return;
    }
    this.sendingRepost = true;
    this.confidentiality.review(comment).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(choice => {
      if (choice?.action === 'publish') {
        this.sendRepost(choice.text);
        return;
      }
      this.sendingRepost = false;
      if (choice) {
        this.reposting?.setValue(choice.text);
        this.notifications.success('network.confidentiality.anonymized');
      }
    });
  }

  private sendRepost(comment: string): void {
    this.sendingRepost = true;
    this.network.repost(this.post.id, comment).pipe(finalize(() => this.sendingRepost = false), takeUntilDestroyed(this.destroyRef)).subscribe({
      next: repost => {
        this.reposting = null;
        this.post = { ...this.post, reposts: this.post.reposts + 1 };
        this.notifications.success('network.post.repostedDone');
        this.reposted.emit(repost);
      },
      error: (error: HttpErrorResponse) => this.notifications.error(postEngage.resolveRepostErrorKey(error))
    });
  }

  /** Turns reposts of the reader's own post off, or on again. */
  toggleRepostsOff(): void {
    if (this.togglingRepostsOff) {
      return;
    }
    this.togglingRepostsOff = true;
    const req$ = this.post.version !== undefined
      ? this.network.repostsOff(this.post.id, !this.post.repostsOff, this.post.version)
      : this.network.repostsOff(this.post.id, !this.post.repostsOff);
    req$.pipe(
      finalize(() => this.togglingRepostsOff = false),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: post => this.post = post,
      error: (error: HttpErrorResponse) => {
        if (error?.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.refreshPost(true);
        } else {
          this.notifications.error('network.post.editError');
        }
      }
    });
  }

  get parts(): postActions.PostSegment[] { return postActions.segments(this.post.text); }
  segmentsOf(text: string | null | undefined): postActions.PostSegment[] { return text ? postActions.segments(text) : []; }
  textOf(part: postActions.PostSegment): string | null { return 'text' in part ? part.text : null; }
  urlOf(part: postActions.PostSegment): string | null { return 'url' in part ? part.url : null; }
  handleOf(part: postActions.PostSegment): string | null { return 'handle' in part ? part.handle : null; }
  tagOf(part: postActions.PostSegment): string | null { return 'tag' in part ? part.tag : null; }
  copyLink(): void { postEngage.copyPostPermalink(this.post.id, this.notifications); }
  report(): void { ReportDialogComponent.open(this.dialog, { target: 'posts', id: this.post.id }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(); }
  rate(facts: PostDetails): string { return postActions.formatPostRate(facts, this.translate); }

  /** Votes for a choice of the poll, or changes the vote. */
  vote(choice: number): void {
    if (this.isVoting) {
      return;
    }
    this.isVoting = true;
    this.network.vote(this.post.id, choice).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: updated => {
        this.isVoting = false;
        this.post = updated;
      },
      error: () => {
        this.isVoting = false;
        this.notifications.error('network.poll.voteError');
      }
    });
  }

  /** Retracts the reader's vote from an open poll. */
  retractVote(): void {
    if (this.isVoting) {
      return;
    }
    this.isVoting = true;
    this.network.retractVote(this.post.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: updated => {
        this.isVoting = false;
        this.post = updated;
      },
      error: () => {
        this.isVoting = false;
        this.notifications.error('network.poll.voteError');
      }
    });
  }

  closePoll(): void {
    if (this.isVoting) {
      return;
    }
    postEngage.confirmClosePoll(this.confirm).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.isVoting) {
        return;
      }
      this.isVoting = true;
      const req$ = this.post.version !== undefined
        ? this.network.closePoll(this.post.id, this.post.version)
        : this.network.closePoll(this.post.id);
      req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: updated => {
          this.isVoting = false;
          this.post = updated;
        },
        error: (error: HttpErrorResponse) => {
          this.isVoting = false;
          if (error?.status === 409) {
            this.notifications.error('errors.recordChangedMeanwhile');
            this.refreshPost(true);
          } else {
            this.notifications.error('network.poll.voteError');
          }
        }
      });
    });
  }

  share(poll: Poll, index: number): number { return postActions.pollChoiceShare(poll, index); }

  /** Counts the post shown to its reader once half of it is in view (an author's own posts aside), for its author's analytics. */
  ngAfterViewInit(): void {
    if (this.post.own || typeof IntersectionObserver === 'undefined') {
      return;
    }
    this.observer = new IntersectionObserver(entries => {
      if (entries.some(entry => entry.isIntersecting)) {
        this.impressions.seen(this.post.id);
        this.observer?.disconnect();
      }
    }, { threshold: 0.5 });
    this.observer.observe(this.host.nativeElement);
  }

  ngOnDestroy(): void {
    this.observer?.disconnect();
  }

  /** Shows the post's analytics to its author, or hides them. */
  toggleInsights(): void {
    if (this.insights) {
      this.insights = null;
      return;
    }
    this.loadingInsights = true;
    this.network.postStats(this.post.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: stats => {
        this.insights = stats;
        this.loadingInsights = false;
        this.cardChanges.markForCheck();
      },
      error: () => {
        this.loadingInsights = false;
        this.notifications.error('network.insights.loadError');
        this.cardChanges.markForCheck();
      }
    });
  }

  /** Pins the post at the top of its author's page, replacing the one pinned, or unpins it. */
  togglePin(): void {
    if (this.togglingPin) {
      return;
    }
    this.togglingPin = true;
    const pin = !this.pinned;
    this.network.pinPost(this.post.id, pin).pipe(
      finalize(() => this.togglingPin = false),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: () => {
        this.pinned = pin;
        this.pinChanged.emit(pin);
        this.notifications.success(pin ? 'network.post.pinnedDone' : 'network.post.unpinnedDone');
        this.cardChanges.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        if (error?.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.refreshPost(true);
        } else {
          this.notifications.error('network.post.pinError');
        }
      }
    });
  }

  /** Sends the post in a message to one or more conversations or members. */
  send(): void {
    SendPostDialogComponent.open(this.dialog, this.post).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(sent => {
      if (sent) {
        this.notifications.success(postEngage.resolvePostSendSuccessKey(sent), undefined, { count: sent });
      }
    });
  }
}
