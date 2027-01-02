import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject, Input } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatChipsModule } from '@angular/material/chips';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule } from '@ngx-translate/core';

import { NetworkFile, NetworkPost, SavedDocument } from '../../../models';
import { NetworkService } from '../../../services/network/network.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { LoadFailedComponent } from '../../../shared/components/load-failed/load-failed.component';
import { PageHeaderComponent } from '../../../shared/components/page-header/page-header.component';
import { confirmAndDeleteFeedPost } from '../feed/network-feed-stream.helper';
import { PostCardComponent } from '../post-card/post-card.component';
import { NetworkFilesComponent } from '../files/network-files.component';
import { NetworkNavComponent } from '../nav/network-nav.component';

/** The reader's saved posts (`/network/saved`), only theirs, filtered by tag, or server-paginated documents they carry. */
@Component({
  selector: 'app-saved-posts',
  imports: [NetworkNavComponent, RouterLink, LoadFailedComponent, PageHeaderComponent, MatButtonModule, MatChipsModule, MatIconModule, MatProgressSpinnerModule, TranslateModule, PostCardComponent, NetworkFilesComponent],
  templateUrl: './saved-posts.component.html',
  styleUrls: ['./saved-posts.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class SavedPostsComponent implements OnInit {
  /** Within the reader's own page, as one of its tabs: without the network's tabs and its own header. */
  @Input() embedded = false;

  private readonly network = inject(NetworkService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private readonly deletingPostIds = new Set<number>();
  private loadSub?: Subscription;
  private docsSub?: Subscription;
  loading = false;
  loadingDocs = false;

  posts: NetworkPost[] = [];
  tags: string[] = [];
  tag: string | null = null;
  page = 0;
  more = false;
  loaded = false;
  loadFailed = false;
  /** The documents of all saved posts, paginated server-side, each linked to its post. */
  documentsOnly = false;
  savedDocs: SavedDocument[] = [];
  docsPage = 0;
  docsMore = false;
  docsLoaded = false;

  /** The documents from the server-paginated endpoint (falling back to loaded posts' documents before first fetch). */
  get documents(): NetworkFile[] {
    if (this.docsLoaded) {
      return this.savedDocs.map(item => item.file);
    }
    return this.posts.flatMap(post => (post.files ?? []).filter(file => file.kind === 'DOCUMENT'));
  }

  showDocuments(on: boolean): void {
    this.documentsOnly = on;
    if (on && !this.docsLoaded) {
      this.loadDocuments(0);
    }
    this.changes.markForCheck();
  }

  loadDocuments(page: number): void {
    if (page > 0 && this.loadingDocs) {
      return;
    }
    this.loadingDocs = true;
    this.docsSub?.unsubscribe();
    this.docsSub = this.network.savedDocuments(page).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: found => {
        this.loadingDocs = false;
        this.savedDocs = page === 0 ? found.documents : [...this.savedDocs, ...found.documents];
        this.docsPage = found.page;
        this.docsMore = found.more;
        this.docsLoaded = true;
        this.changes.markForCheck();
      },
      error: () => {
        this.loadingDocs = false;
        this.notifications.error('network.savedPosts.loadError');
        this.changes.markForCheck();
      }
    });
  }

  ngOnInit(): void {
    this.load(0);
  }

  filter(tag: string | null): void {
    this.documentsOnly = false;
    this.tag = tag;
    this.load(0);
  }

  load(page: number): void {
    if (page > 0 && this.loading) {
      return;
    }
    this.loading = true;
    if (page === 0) {
      this.loadFailed = false;
    }
    this.loadSub?.unsubscribe();
    this.loadSub = this.network.saved(this.tag, page).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: saved => {
        this.loading = false;
        this.posts = page === 0 ? saved.page.posts : [...this.posts, ...saved.page.posts];
        this.tags = saved.tags;
        this.page = saved.page.page;
        this.more = saved.page.more;
        this.loaded = true;
        this.loadFailed = false;
        this.changes.markForCheck();
      },
      error: () => {
        this.loading = false;
        if (page === 0) {
          this.loadFailed = true;
        }
        this.notifications.error('network.savedPosts.loadError');
        this.changes.markForCheck();
      }
    });
  }

  /** A post taken off the list leaves the page. */
  changed(post: NetworkPost): void {
    if (!post.bookmarked) {
      this.posts = this.posts.filter(item => item.id !== post.id);
      this.savedDocs = this.savedDocs.filter(item => item.postId !== post.id);
      this.changes.markForCheck();
    }
  }

  /** A post deleted by its author leaves the page once confirmed and removed on the server. */
  removed(post: NetworkPost): void {
    confirmAndDeleteFeedPost(this.confirm, this.network, this.notifications, post, () => {
      this.posts = this.posts.filter(item => item.id !== post.id);
      this.savedDocs = this.savedDocs.filter(item => item.postId !== post.id);
      this.changes.markForCheck();
    }, this.destroyRef, {
      deletingIds: this.deletingPostIds,
      onConflict: () => this.load(0)
    });
  }
}
