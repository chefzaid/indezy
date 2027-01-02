import { ChangeDetectionStrategy, Component, DestroyRef, ElementRef, EventEmitter, Input, OnChanges, OnInit, Output, SimpleChanges, ViewChild, inject } from '@angular/core';
import { DatePipe, NgTemplateOutlet } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatDialog } from '@angular/material/dialog';
import { MatMenuModule } from '@angular/material/menu';
import { TranslateModule } from '@ngx-translate/core';
import { MentionsDirective } from '../mentions/mentions.directive';

import { NetworkComment, NetworkPost, isHeld } from '../../../models';
import { NetworkService } from '../../../services/network/network.service';
import { ConfidentialityGuardService } from '../confidentiality/confidentiality-guard.service';
import { ReportDialogComponent } from '../report-dialog/report-dialog.component';
import { MemberAvatarComponent } from '../avatar/member-avatar.component';
import { TimeAgoPipe } from '../time-ago/time-ago.pipe';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';

export const COMMENT_MAX = 1500;

/**
 * The comments under a post: the pinned one first, each with its replies, a box to comment or reply, and the actions of
 * each comment's writer (delete) and of the post's author (pin, hide).
 */
@Component({
  selector: 'app-post-comments',
  imports: [MentionsDirective, MemberAvatarComponent, TimeAgoPipe, DatePipe, NgTemplateOutlet, ReactiveFormsModule, RouterLink, MatButtonModule, MatFormFieldModule, MatIconModule, MatInputModule, MatMenuModule,
    TranslateModule],
  templateUrl: './post-comments.component.html',
  styleUrls: ['./post-comments.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class PostCommentsComponent implements OnInit, OnChanges {
  private readonly network = inject(NetworkService);
  private readonly confidentiality = inject(ConfidentialityGuardService);
  private readonly dialog = inject(MatDialog);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly destroyRef = inject(DestroyRef);
  private loadSub?: Subscription;

  @Input({ required: true }) post!: NetworkPost;
  /** How many comments the reader sees once one changed here, for the post's count. */
  @Output() readonly counted = new EventEmitter<number>();
  /** Tells the parent post card when an author action mutated the post row (pin comment / mark answer). */
  @Output() readonly postMutated = new EventEmitter<void>();
  /** Tells the parent post card to refresh after a 409 Conflict on a post-level action. */
  @Output() readonly postConflict = new EventEmitter<void>();
  @ViewChild('commentInput') commentInput?: ElementRef<HTMLTextAreaElement>;

  readonly max = COMMENT_MAX;
  readonly draft = new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(COMMENT_MAX)] });
  comments: NetworkComment[] = [];
  /** The comment being answered; none to comment the post itself. */
  replyTo: NetworkComment | null = null;
  /** The comment whose like is being saved. */
  liking: number | null = null;
  readonly busyIds = new Set<number>();
  isSending = false;

  ngOnInit(): void {
    // The post brings its count along: only a change made here tells it again.
    this.load(false);
  }

  ngOnChanges(changes: SimpleChanges): void {
    const change = changes['post'];
    if (change && !change.firstChange && change.previousValue?.id !== change.currentValue?.id) {
      this.comments = [];
      this.replyTo = null;
      this.draft.reset('');
      this.load(false);
    }
  }

  load(recount = true): void {
    this.loadSub?.unsubscribe();
    this.loadSub = this.network.comments(this.post.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: comments => {
        this.comments = comments;
        if (recount) {
          this.counted.emit(comments.reduce((count, comment) => count + 1 + comment.replies.length, 0));
        }
      },
      error: () => this.notifications.error('network.post.commentError')
    });
  }

  send(): void {
    const text = this.draft.value.trim();
    if (!text || this.isSending) {
      return;
    }
    this.isSending = true;
    this.confidentiality.review(text).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(choice => {
      if (choice?.action === 'publish') {
        this.commentNow(choice.text);
        return;
      }
      this.isSending = false;
      if (choice) {
        this.draft.setValue(choice.text);
        this.notifications.success('network.confidentiality.anonymized');
      }
    });
  }

  /** Comments the text checked for the workspace's names. */
  private commentNow(text: string): void {
    this.network.comment(this.post.id, text, this.replyTo?.id ?? null).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: answer => {
        this.isSending = false;
        this.draft.reset('');
        this.replyTo = null;
        if (isHeld(answer)) {
          this.notifications.success('network.feed.held');
          return;
        }
        this.load();
      },
      error: (error: HttpErrorResponse) => {
        this.isSending = false;
        this.notifications.error(error.status === 429 ? 'network.post.tooManyComments' : 'network.post.commentError');
      }
    });
  }

  startReply(comment: NetworkComment): void {
    this.replyTo = comment;
    queueMicrotask(() => this.commentInput?.nativeElement.focus());
  }

  /** Likes the comment, or no longer, keeping its place in the thread. */
  toggleLike(comment: NetworkComment): void {
    if (this.liking !== null) {
      return;
    }
    this.liking = comment.id;
    this.network.likeComment(comment.id, !comment.liked).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: updated => {
        this.liking = null;
        comment.likes = updated.likes;
        comment.liked = updated.liked;
      },
      error: () => {
        this.liking = null;
        this.notifications.error('network.post.likeError');
      }
    });
  }

  remove(comment: NetworkComment): void {
    if (this.busyIds.has(comment.id)) {
      return;
    }
    this.confirm.confirm({ messageKey: 'network.post.deleteComment', confirmKey: 'common.delete', danger: true })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(confirmed => {
        if (confirmed && !this.busyIds.has(comment.id)) {
          this.busyIds.add(comment.id);
          this.network.deleteComment(comment.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
            next: () => {
              this.busyIds.delete(comment.id);
              this.load();
            },
            error: () => {
              this.busyIds.delete(comment.id);
              this.notifications.error('common.deleteError');
            }
          });
        }
      });
  }

  hide(comment: NetworkComment): void {
    if (this.busyIds.has(comment.id)) {
      return;
    }
    this.busyIds.add(comment.id);
    const req$ = comment.version !== undefined
      ? this.network.hideComment(comment.id, !comment.hidden, comment.version)
      : this.network.hideComment(comment.id, !comment.hidden);
    req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.busyIds.delete(comment.id);
        this.load();
      },
      error: (error: HttpErrorResponse) => {
        this.busyIds.delete(comment.id);
        if (error?.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.load();
        } else {
          this.notifications.error('network.post.commentError');
        }
      }
    });
  }

  mutatingPost = false;

  pin(comment: NetworkComment): void {
    if (this.mutatingPost || this.busyIds.has(comment.id)) {
      return;
    }
    this.mutatingPost = true;
    this.busyIds.add(comment.id);
    const target = comment.pinned ? null : comment.id;
    const req$ = this.post.version !== undefined
      ? this.network.pinComment(this.post.id, target, this.post.version)
      : this.network.pinComment(this.post.id, target);
    req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.mutatingPost = false;
        this.busyIds.delete(comment.id);
        if (this.post.version !== undefined) {
          this.post.version += 1;
        }
        this.postMutated.emit();
        this.load();
      },
      error: (error: HttpErrorResponse) => {
        this.mutatingPost = false;
        this.busyIds.delete(comment.id);
        if (error?.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.postConflict.emit();
          this.load();
        } else {
          this.notifications.error('network.post.commentError');
        }
      }
    });
  }

  /** Marks a reply as the answer to the reader's question, or no longer. */
  markAnswer(comment: NetworkComment): void {
    if (this.mutatingPost || this.busyIds.has(comment.id)) {
      return;
    }
    this.mutatingPost = true;
    this.busyIds.add(comment.id);
    const answer = comment.id === this.post.answerCommentId ? null : comment.id;
    const req$ = this.post.version !== undefined
      ? this.network.answer(this.post.id, answer, this.post.version)
      : this.network.answer(this.post.id, answer);
    req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.mutatingPost = false;
        this.busyIds.delete(comment.id);
        this.post.answerCommentId = answer;
        if (this.post.version !== undefined) {
          this.post.version += 1;
        }
        this.postMutated.emit();
      },
      error: (error: HttpErrorResponse) => {
        this.mutatingPost = false;
        this.busyIds.delete(comment.id);
        if (error?.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.postConflict.emit();
          this.load();
        } else {
          this.notifications.error('network.post.commentError');
        }
      }
    });
  }

  /** Reports another member's comment to the moderators. */
  report(comment: NetworkComment): void {
    ReportDialogComponent.open(this.dialog, { target: 'comments', id: comment.id }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe();
  }
}
