import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpClient, HttpContext, HttpErrorResponse, HttpHeaders } from '@angular/common/http';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule } from '@ngx-translate/core';
import { Observable, Subscription } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { PublicSavedSearchEmails } from '../../models/offer.models';
import { NetworkService } from '../../services/network/network.service';
import { OfferService } from '../../services/offer/offer.service';
import { UserManagementService } from '../../services/user-management/user-management.service';
import { PublicPageHeaderComponent } from '../../shared/components/public-page-header/public-page-header.component';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';

export type UnsubscribeKind = 'saved-search' | 'weekly-digest' | 'network-messages' | 'network-notifications';

interface SimpleUnsubscribeStatus {
  subscribed: boolean;
  language: 'FR' | 'EN';
}

const TOKEN_HEADER = 'X-Email-Token';

/**
 * The no-login page an email's unsubscribe link opens (saved searches, weekly digest, network messages, network
 * notifications), plus a global "Unsubscribe from all non-transactional emails" action. The token comes after #
 * so it never reaches server access logs or Referer headers.
 */
@Component({
  selector: 'app-emails-unsubscribe',
  imports: [RouterLink, MatButtonModule, MatCardModule, MatIconModule, MatProgressSpinnerModule, TranslateModule, PublicPageHeaderComponent, LoadFailedComponent],
  templateUrl: './emails-unsubscribe.component.html',
  styleUrls: ['./emails-unsubscribe.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class EmailsUnsubscribeComponent implements OnInit {
  private readonly route = inject(ActivatedRoute);
  private readonly http = inject(HttpClient);
  private readonly offers = inject(OfferService);
  private readonly userManagement = inject(UserManagementService, { optional: true });
  private readonly network = inject(NetworkService, { optional: true });
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private loadSub?: Subscription;

  kind: UnsubscribeKind = 'saved-search';
  view?: PublicSavedSearchEmails;
  subscribed = true;
  allStopped = false;
  loading = true;
  invalidLink = false;
  /** The link could not be read (offline, a server error), not that it leads nowhere: worth trying again. */
  loadFailed = false;
  sending = false;
  failed = false;
  private token = '';

  ngOnInit(): void {
    const dataKind = this.route.snapshot.data?.['kind'] as UnsubscribeKind | undefined;
    this.kind = dataKind ?? 'saved-search';
    if (this.route.fragment) {
      this.route.fragment.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(fragment => this.applyFragment(fragment));
    } else {
      this.applyFragment(this.route.snapshot.fragment);
    }
  }

  private applyFragment(fragment: string | null | undefined): void {
    this.token = (fragment ?? this.route.snapshot.fragment ?? '').trim();
    if (!this.token) {
      this.loading = false;
      this.invalidLink = true;
      this.changes.markForCheck();
      return;
    }
    this.load();
  }

  get isStopped(): boolean {
    return this.allStopped || (this.kind === 'saved-search' ? this.view?.frequency === 'OFF' : !this.subscribed);
  }

  load(): void {
    this.loadSub?.unsubscribe();
    this.loading = true;
    this.loadFailed = false;
    this.invalidLink = false;
    this.changes.markForCheck();
    if (this.kind === 'saved-search') {
      this.loadSub = this.offers.publicSearchEmails(this.token).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: view => this.show(view),
        error: (error: HttpErrorResponse) => this.handleLoadError(error)
      });
      return;
    }
    this.loadSub = this.http.get<SimpleUnsubscribeStatus>(`${this.publicBase()}/status`, this.tokenOptions(true))
      .pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: status => {
          this.subscribed = status.subscribed;
          this.loading = false;
          this.changes.markForCheck();
        },
        error: (error: HttpErrorResponse) => this.handleLoadError(error)
      });
  }

  unsubscribe(): void {
    if (this.sending) {
      return;
    }
    this.sending = true;
    this.failed = false;
    this.changes.markForCheck();
    const call: Observable<unknown> = this.kind === 'saved-search' ?
      this.offers.unsubscribeSearchEmails(this.token) :
      this.http.post<SimpleUnsubscribeStatus>(`${this.publicBase()}/unsubscribe`, null, this.tokenOptions(false));
    call.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: result => {
        this.sending = false;
        this.userManagement?.syncUserVersion(null);
        if (this.kind === 'network-notifications') {
          this.network?.syncMemberVersion?.(null);
        }
        if (this.kind === 'saved-search') {
          this.show(result as PublicSavedSearchEmails);
        } else {
          this.subscribed = false;
          this.loading = false;
          this.changes.markForCheck();
        }
      },
      error: () => {
        this.sending = false;
        this.failed = true;
        this.changes.markForCheck();
      }
    });
  }

  unsubscribeAll(): void {
    if (this.sending) {
      return;
    }
    this.sending = true;
    this.failed = false;
    this.changes.markForCheck();
    const url = this.kind === 'saved-search' ?
      `${environment.apiUrl}/public/saved-search-emails/unsubscribe-all` :
      `${this.publicBase()}/unsubscribe-all`;
    this.http.post(url, null, this.tokenOptions(false)).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: result => {
        this.sending = false;
        this.userManagement?.syncUserVersion(null);
        this.network?.syncMemberVersion?.(null);
        this.allStopped = true;
        this.subscribed = false;
        if (this.kind === 'saved-search') {
          this.view = result as PublicSavedSearchEmails;
        }
        this.changes.markForCheck();
      },
      error: () => {
        this.sending = false;
        this.failed = true;
        this.changes.markForCheck();
      }
    });
  }

  private publicBase(): string {
    return `${environment.apiUrl}/public/${this.kind}`;
  }

  private tokenOptions(silent: boolean): { headers: HttpHeaders; context?: HttpContext } {
    const headers = new HttpHeaders({ [TOKEN_HEADER]: this.token });
    return silent ? { headers, context: new HttpContext().set(SILENT_HTTP_ERRORS, true) } : { headers };
  }

  private handleLoadError(error: HttpErrorResponse): void {
    this.loading = false;
    this.invalidLink = error.status === 404;
    this.loadFailed = !this.invalidLink;
    this.changes.markForCheck();
  }

  private show(view: PublicSavedSearchEmails): void {
    this.view = view;
    this.loading = false;
    this.changes.markForCheck();
  }
}
