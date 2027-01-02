import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule } from '@ngx-translate/core';

import { PublicNetworkInvitation } from '../../models';
import { ConfirmDialogService } from '../../shared/services/confirm-dialog.service';
import { NetworkInvitationsService } from '../../services/network/network-invitations.service';
import { PublicPageHeaderComponent } from '../../shared/components/public-page-header/public-page-header.component';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';

/**
 * The page an invitation to the network opens, without an account (`/network-invitation#<token>`): who invites, a link
 * to create an account, and a button never to be invited again, so a mailbox's link scanner declines nothing. The token
 * comes after the #, so it never reaches a server log.
 */
@Component({
  selector: 'app-network-invitation',
  imports: [RouterLink, MatButtonModule, MatCardModule, MatIconModule, MatProgressSpinnerModule, TranslateModule, PublicPageHeaderComponent, LoadFailedComponent],
  templateUrl: './network-invitation.component.html',
  styleUrls: ['../emails-unsubscribe/emails-unsubscribe.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class NetworkInvitationComponent implements OnInit {
  private readonly route = inject(ActivatedRoute);
  private readonly invitations = inject(NetworkInvitationsService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);

  view?: PublicNetworkInvitation;
  loading = true;
  invalidLink = false;
  /** The link could not be read (offline, a server error), not that it leads nowhere: worth trying again. */
  loadFailed = false;
  sending = false;
  failed = false;
  private token = '';

  ngOnInit(): void {
    this.token = (this.route.snapshot.fragment ?? '').trim();
    if (!this.token) {
      this.loading = false;
      this.invalidLink = true;
      return;
    }
    this.load();
  }

  private loadSub?: import('rxjs').Subscription;

  load(): void {
    this.loadSub?.unsubscribe();
    this.loading = true;
    this.loadFailed = false;
    this.loadSub = this.invitations.read(this.token).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: view => this.show(view),
      error: (error: HttpErrorResponse) => {
        this.loading = false;
        this.invalidLink = error.status === 404;
        this.loadFailed = !this.invalidLink;
        this.changes.markForCheck();
      }
    });
  }

  /** Never to be invited to the network again (confirmed because the block is permanent). */
  decline(): void {
    if (this.sending) {
      return;
    }
    this.confirm.confirm({
      titleKey: 'networkInvitation.declineTitle',
      messageKey: 'networkInvitation.declineConfirm',
      confirmKey: 'networkInvitation.decline',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.sending) {
        return;
      }
      this.sending = true;
      this.failed = false;
      this.changes.markForCheck();
      this.invitations.decline(this.token).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: view => {
          this.sending = false;
          this.show(view);
        },
        error: () => {
          this.sending = false;
          this.failed = true;
          this.changes.markForCheck();
        }
      });
    });
  }

  private show(view: PublicNetworkInvitation): void {
    this.view = view;
    this.loading = false;
    this.changes.markForCheck();
  }
}
