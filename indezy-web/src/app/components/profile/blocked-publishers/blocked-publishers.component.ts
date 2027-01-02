import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule } from '@ngx-translate/core';
import { Subscription } from 'rxjs';
import { OfferPublisherBlock, publisherKey } from '../../../models/offer.models';
import { NotificationService } from '../../../services/notification/notification.service';
import { OfferService } from '../../../services/offer/offer.service';
import { LoadFailedComponent } from '../../../shared/components/load-failed/load-failed.component';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';

/** The profile's blocklist: publishers whose offers stay out of the offer feed, added by name or from an offer's menu. */
@Component({
  selector: 'app-blocked-publishers',
  imports: [FormsModule, RouterLink, MatButtonModule, MatCardModule, MatFormFieldModule, MatIconModule, MatInputModule,
    MatProgressSpinnerModule, LoadFailedComponent, TranslateModule],
  templateUrl: './blocked-publishers.component.html',
  styleUrls: ['./blocked-publishers.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class BlockedPublishersComponent implements OnInit {
  blocks: OfferPublisherBlock[] = [];
  loading = true;
  failed = false;
  saving = false;
  readonly removingIds = new Set<number>();
  name = '';

  private readonly offerService = inject(OfferService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private loadSub?: Subscription;

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.loadSub?.unsubscribe();
    this.loading = true;
    this.failed = false;
    this.changes.markForCheck();
    this.loadSub = this.offerService.blockedPublishers().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: blocks => {
        this.blocks = blocks;
        this.loading = false;
        this.failed = false;
        this.changes.markForCheck();
      },
      error: () => {
        this.failed = true;
        this.loading = false;
        this.changes.markForCheck();
      }
    });
  }

  /** The typed name has a letter or a digit. */
  get canAdd(): boolean {
    return !this.saving && publisherKey(this.name) !== '';
  }

  add(): void {
    if (!this.canAdd) {
      return;
    }
    this.saving = true;
    this.offerService.blockPublisher(this.name.trim()).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: block => {
        this.saving = false;
        this.name = '';
        if (!this.blocks.some(known => known.id === block.id)) {
          this.blocks = [...this.blocks, block].sort((a, b) => a.name.localeCompare(b.name));
        }
        this.notifications.success('offers.notifications.publisherBlocked', 4000, { publisher: block.name });
        this.changes.markForCheck();
      },
      error: () => {
        this.saving = false;
        this.changes.markForCheck();
      }
    });
  }

  remove(block: OfferPublisherBlock): void {
    if (this.removingIds.has(block.id)) {
      return;
    }
    this.confirm.confirm({
      messageKey: 'profile.blockedPublishers.unblockConfirm',
      messageParams: { publisher: block.name },
      confirmKey: 'offers.publisher.unblock'
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.removingIds.has(block.id)) {
        return;
      }
      this.removingIds.add(block.id);
      const before = this.blocks;
      this.blocks = this.blocks.filter(known => known.id !== block.id);
      this.changes.markForCheck();
      this.offerService.unblockPublisher(block.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.removingIds.delete(block.id);
          this.notifications.success('profile.blockedPublishers.unblocked', 4000, { publisher: block.name });
          this.changes.markForCheck();
        },
        error: () => {
          this.removingIds.delete(block.id);
          this.blocks = before;
          this.changes.markForCheck();
        }
      });
    });
  }
}
