import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule } from '@ngx-translate/core';
import { EMPTY, catchError, map, switchMap } from 'rxjs';

import { NetworkPost } from '../../../models';
import { NetworkService } from '../../../services/network/network.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { LoadFailedComponent } from '../../../shared/components/load-failed/load-failed.component';
import { PostCardComponent } from '../post-card/post-card.component';
import { MemberCardComponent } from '../member-card/member-card.component';
import { NetworkNavComponent } from '../nav/network-nav.component';

/** A post's own page (`/network/posts/:id`): the post with its comments open, reached from notifications, search and links. */
@Component({
  selector: 'app-post-page',
  imports: [NetworkNavComponent, MemberCardComponent, LoadFailedComponent, RouterLink, MatButtonModule, MatIconModule, MatProgressSpinnerModule, TranslateModule, PostCardComponent],
  template: `<div class="post-page">
    <app-network-nav [back]="true"></app-network-nav>
    @if (loading) {
      <div class="loading-container"><mat-spinner diameter="36" [attr.aria-label]="'common.loading' | translate"></mat-spinner></div>
    } @else if (post) {
      <div class="post-layout">
        <!-- The page's title for screen readers: the card shows the author and the post. -->
        <h1 class="cdk-visually-hidden">{{ 'network.postPage.title' | translate: { name: post.author.firstName + ' ' + post.author.lastName } }}</h1>
        <app-post-card [post]="post" [commentsOpen]="true" (deleted)="remove($event)" data-post-page></app-post-card>
        <aside class="author" aria-labelledby="post-author-title" data-post-author>
          <h2 class="cdk-visually-hidden" id="post-author-title">{{ 'network.postPage.author' | translate }}</h2>
          <app-member-card [card]="post.author"></app-member-card>
          <a mat-stroked-button [routerLink]="['/m', post.author.handle]" class="author-page" data-post-author-page>
            {{ 'network.postPage.authorPage' | translate }}
          </a>
        </aside>
      </div>
    } @else if (missing) {
      <section class="missing" data-post-missing>
        <mat-icon aria-hidden="true">search_off</mat-icon>
        <p>{{ 'network.postPage.missing' | translate }}</p>
      </section>
    } @else if (loadFailed) {
      <app-load-failed messageKey="network.feed.loadError" (retry)="reload()"></app-load-failed>
    }
  </div>`,
  styles: [`.post-page { display: flex; flex-direction: column; gap: 12px; width: 100%; max-width: var(--app-network-width); margin: 0 auto; }
    /* The post and its comments in a readable column, its author beside it on a wide screen, under it on a narrow one. */
    .post-layout { display: grid; grid-template-columns: minmax(0, 880px) 320px; justify-content: start; align-items: start; gap: 24px; }
    .author { position: sticky; top: 64px; max-height: calc(100dvh - 80px); overflow-y: auto; scrollbar-width: thin; display: flex; flex-direction: column; gap: 12px; }
    .author-page { border-radius: 999px; }
    @media (max-width: 1199.98px) { .post-layout { grid-template-columns: minmax(0, 1fr); } .author { position: static; max-height: none; overflow-y: visible; } }
    .missing { display: flex; flex-direction: column; align-items: center; gap: 8px; padding: 32px 16px; color: var(--app-text-muted);
      text-align: center; border: 1px solid var(--app-border); border-radius: var(--app-radius); background: var(--app-surface); box-shadow: var(--app-card-shadow); }
    .missing mat-icon { width: 40px; height: 40px; font-size: 40px; }`],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class PostPageComponent implements OnInit {
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly network = inject(NetworkService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);

  post: NetworkPost | null = null;
  loading = true;
  /** The post is gone, or the reader cannot read it. */
  missing = false;
  loadFailed = false;
  private currentId: number | null = null;

  ngOnInit(): void {
    this.route.paramMap.pipe(
      map(params => Number(params.get('id'))),
      switchMap(id => {
        this.currentId = id;
        this.loading = true;
        this.missing = false;
        this.loadFailed = false;
        this.changes.markForCheck();
        return this.network.onePost(id).pipe(
          catchError((error: HttpErrorResponse) => {
            this.post = null;
            this.loading = false;
            this.missing = error.status === 404;
            this.loadFailed = !this.missing;
            if (!this.missing) {
              this.notifications.error('network.feed.loadError');
            }
            this.changes.markForCheck();
            return EMPTY;
          })
        );
      }),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe(post => {
      this.post = post;
      this.loading = false;
      this.missing = false;
      this.loadFailed = false;
      this.changes.markForCheck();
    });
  }

  private reloadSub?: import('rxjs').Subscription;

  reload(): void {
    if (this.currentId === null) {
      return;
    }
    this.reloadSub?.unsubscribe();
    this.loading = true;
    this.loadFailed = false;
    this.changes.markForCheck();
    this.reloadSub = this.network.onePost(this.currentId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: post => {
        this.post = post;
        this.loading = false;
        this.missing = false;
        this.loadFailed = false;
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.loading = false;
        this.missing = error.status === 404;
        this.loadFailed = !this.missing;
        if (!this.missing) {
          this.notifications.error('network.feed.loadError');
        }
        this.changes.markForCheck();
      }
    });
  }

  private deleting = false;

  remove(post: NetworkPost): void {
    if (this.deleting) {
      return;
    }
    this.confirm.confirm({ messageKey: 'network.feed.deleteConfirm', confirmKey: 'common.delete', danger: true })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(confirmed => {
        if (!confirmed || this.deleting) {
          return;
        }
        this.deleting = true;
        const req$ = post.version !== undefined ? this.network.deletePost(post.id, post.version) : this.network.deletePost(post.id);
        req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
          next: () => {
            this.deleting = false;
            this.notifications.success('network.feed.deleted');
            void this.router.navigate(['/network']);
          },
          error: (error: unknown) => {
            this.deleting = false;
            if (error instanceof HttpErrorResponse && error.status === 409) {
              this.notifications.error('errors.recordChangedMeanwhile');
              this.reload();
              return;
            }
            this.notifications.error('common.deleteError');
          }
        });
      });
  }
}
