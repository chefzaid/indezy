import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, EventEmitter, Input, OnInit, Output, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { MatTooltipModule } from '@angular/material/tooltip';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Subscription, catchError, filter, of, switchMap } from 'rxjs';
import { OfferQuery, SavedOfferSearch, SavedSearchEmailsUpdate } from '../../../models/offer.models';
import { OfferService } from '../../../services/offer/offer.service';
import { OfferAlertsService } from '../../../services/offer/offer-alerts.service';
import { countActiveFilters, offerQueryFromSaved, sameOfferFilters } from '../../../services/offer/offer-query';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { SaveSearchDialogComponent, SaveSearchDialogData } from '../save-search-dialog/save-search-dialog.component';
import { OfferSearchSuggestionsComponent } from '../offer-search-suggestions/offer-search-suggestions.component';
import {
  SavedSearchEmailsDialogComponent,
  SavedSearchEmailsDialogData
} from '../saved-search-emails-dialog/saved-search-emails-dialog.component';

/**
 * The workspace's saved searches above the feed, each with the offers found for it since it was last opened, the
 * button that saves the current filters, and the searches suggested from the profile: shown at once while nothing is
 * saved, or when the page was opened to see them.
 */
@Component({
  selector: 'app-offer-saved-searches',
  imports: [MatButtonModule, MatIconModule, MatMenuModule, MatTooltipModule, TranslateModule, OfferSearchSuggestionsComponent],
  templateUrl: './offer-saved-searches.component.html',
  styleUrls: ['./offer-saved-searches.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class OfferSavedSearchesComponent implements OnInit {
  /** The feed's current query: what saving keeps. */
  @Input({ required: true }) query!: OfferQuery;
  /** A saved search was opened: the feed shows its query. */
  @Output() searchOpened = new EventEmitter<OfferQuery>();

  searches: SavedOfferSearch[] = [];
  showSuggestions = false;

  private readonly offerService = inject(OfferService);
  private readonly alerts = inject(OfferAlertsService);
  private readonly dialog = inject(MatDialog);
  private readonly confirmDialog = inject(ConfirmDialogService);
  private readonly notifications = inject(NotificationService);
  private readonly translate = inject(TranslateService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private loadSub?: Subscription;

  ngOnInit(): void {
    this.loadSearches(true);
  }

  private loadSearches(initial = false): void {
    this.loadSub?.unsubscribe();
    this.loadSub = this.offerService.savedSearches()
      .pipe(catchError(() => of([] as SavedOfferSearch[])), takeUntilDestroyed(this.destroyRef))
      .subscribe(searches => {
        this.searches = searches;
        if (initial) {
          this.showSuggestions = this.showSuggestions || history.state?.openSuggestions === true || !searches.length && !suggestionsClosed();
        }
        this.changes.markForCheck();
      });
  }

  toggleSuggestions(): void {
    this.showSuggestions = !this.showSuggestions;
    rememberSuggestionsClosed(!this.showSuggestions);
    this.changes.markForCheck();
  }

  /** A suggestion was saved: it joins the saved searches. */
  addSaved(saved: SavedOfferSearch): void {
    this.searches = [...this.searches, saved].sort((a, b) => a.name.localeCompare(b.name));
    this.changes.markForCheck();
  }

  get canSave(): boolean {
    return countActiveFilters(this.query) > 0;
  }

  save(): void {
    const name = this.query.q?.trim() || this.query.skills[0] || this.translate.instant('offers.savedSearches.defaultName');
    const data: SaveSearchDialogData = { name };
    this.dialog.open<SaveSearchDialogComponent, SaveSearchDialogData, string>(SaveSearchDialogComponent, { data, width: '440px', maxWidth: '95vw' })
      .afterClosed()
      .pipe(
        filter((name): name is string => !!name),
        switchMap(name => this.offerService.saveSearch(name, this.query)),
        takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: saved => {
          this.addSaved(saved);
          this.notifications.success('offers.savedSearches.saved', 4000, { name: saved.name });
        },
        error: (error: HttpErrorResponse) =>
          this.notifications.error(error.status === 409 ? 'offers.savedSearches.errors.conflict' : 'offers.savedSearches.errors.save')
      });
  }

  /** Shows the search's offers and marks it opened, refreshing its server-side @Version so follow-up edits never 409. */
  open(search: SavedOfferSearch): void {
    this.searches = this.searches.map(item => item.id === search.id ? { ...item, newOffers: 0 } : item);
    this.changes.markForCheck();
    this.offerService.openSearch(search.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: updated => {
        if (updated) {
          this.searches = this.searches.map(item => item.id === updated.id ? { ...item, ...updated, newOffers: 0 } : item);
          this.changes.markForCheck();
        }
        this.alerts.refresh();
      },
      error: () => undefined
    });
    this.searchOpened.emit(offerQueryFromSaved(search.filters));
  }

  /** Whether the current feed filters can replace a saved search's filters. */
  canUpdateFilters(search: SavedOfferSearch): boolean {
    return this.canSave && !sameOfferFilters(this.query, offerQueryFromSaved(search.filters));
  }

  isSearchBusy(id: number): boolean {
    return this.updatingSearchIds.has(id) || this.removingIds.has(id);
  }

  /** Renames a saved search in place without disturbing its email schedule or filters. */
  rename(search: SavedOfferSearch): void {
    if (this.isSearchBusy(search.id)) {
      return;
    }
    const data: SaveSearchDialogData = { name: search.name };
    this.dialog.open<SaveSearchDialogComponent, SaveSearchDialogData, string>(SaveSearchDialogComponent, { data, width: '440px', maxWidth: '95vw' })
      .afterClosed()
      .pipe(
        filter((name): name is string => !!name && name.trim() !== search.name && !this.isSearchBusy(search.id)),
        switchMap(name => {
          this.updatingSearchIds.add(search.id);
          this.changes.markForCheck();
          return search.version !== undefined
            ? this.offerService.updateSearch(search.id, name, offerQueryFromSaved(search.filters), search.version)
            : this.offerService.updateSearch(search.id, name, offerQueryFromSaved(search.filters));
        }),
        takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: updated => {
          this.updatingSearchIds.delete(search.id);
          this.searches = this.searches.map(item => item.id === updated.id ? updated : item)
            .sort((a, b) => a.name.localeCompare(b.name));
          this.notifications.success('offers.savedSearches.updated', 4000, { name: updated.name });
          this.changes.markForCheck();
        },
        error: (error: HttpErrorResponse) => {
          this.updatingSearchIds.delete(search.id);
          if (error.status === 409) {
            this.loadSearches();
            this.notifications.error('offers.savedSearches.errors.conflict');
          } else {
            this.notifications.error('offers.savedSearches.errors.update');
          }
          this.changes.markForCheck();
        }
      });
  }

  private readonly updatingSearchIds = new Set<number>();

  /** Replaces a saved search's filters with the feed's current filters while preserving its email schedule. */
  updateFilters(search: SavedOfferSearch): void {
    if (!this.canUpdateFilters(search) || this.isSearchBusy(search.id)) {
      return;
    }
    this.updatingSearchIds.add(search.id);
    this.changes.markForCheck();
    const update$ = search.version !== undefined
      ? this.offerService.updateSearch(search.id, search.name, this.query, search.version)
      : this.offerService.updateSearch(search.id, search.name, this.query);
    update$
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: updated => {
          this.updatingSearchIds.delete(search.id);
          this.searches = this.searches.map(item => item.id === updated.id ? updated : item);
          this.alerts.refresh();
          this.notifications.success('offers.savedSearches.updated', 4000, { name: updated.name });
          this.changes.markForCheck();
        },
        error: (error: HttpErrorResponse) => {
          this.updatingSearchIds.delete(search.id);
          if (error.status === 409) {
            this.notifications.error('errors.recordChangedMeanwhile');
            this.loadSearches();
          } else {
            this.notifications.error('offers.savedSearches.errors.update');
          }
          this.changes.markForCheck();
        }
      });
  }

  /** Asks how often the search should email its new offers, and keeps the answer. */
  editEmails(search: SavedOfferSearch): void {
    if (this.isSearchBusy(search.id)) {
      return;
    }
    const data: SavedSearchEmailsDialogData = { search };
    this.dialog.open<SavedSearchEmailsDialogComponent, SavedSearchEmailsDialogData, SavedSearchEmailsUpdate>(SavedSearchEmailsDialogComponent,
      { data, width: '480px', maxWidth: '95vw' })
      .afterClosed()
      .pipe(
        filter((emails): emails is SavedSearchEmailsUpdate => !!emails && !this.isSearchBusy(search.id)),
        switchMap(emails => {
          this.updatingSearchIds.add(search.id);
          this.changes.markForCheck();
          return this.offerService.updateSearchEmails(
            search.id, search.version !== undefined ? { ...emails, version: search.version } : emails);
        }),
        takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: updated => {
          this.updatingSearchIds.delete(search.id);
          this.searches = this.searches.map(item => item.id === updated.id ? { ...updated, newOffers: item.newOffers } : item);
          this.notifications.success(`offers.savedSearches.emails.saved.${updated.emails.frequency}`, 4000, { name: updated.name });
          this.changes.markForCheck();
        },
        error: (error: HttpErrorResponse) => {
          this.updatingSearchIds.delete(search.id);
          if (error.status === 409) {
            this.notifications.error('errors.recordChangedMeanwhile');
            this.loadSearches();
          } else {
            this.notifications.error('offers.savedSearches.emails.error');
          }
          this.changes.markForCheck();
        }
      });
  }

  /** The icon of a search's emails: on, stopped after 60 unopened days, or off. */
  emailIcon(search: SavedOfferSearch): string {
    if (search.emails.frequency !== 'OFF') {
      return 'notifications_active';
    }
    return search.emails.stoppedAt ? 'notifications_paused' : 'notifications_none';
  }

  readonly removingIds = new Set<number>();

  remove(search: SavedOfferSearch): void {
    if (this.isSearchBusy(search.id)) {
      return;
    }
    this.confirmDialog.confirm({
      titleKey: 'offers.savedSearches.deleteTitle',
      messageKey: 'offers.savedSearches.deleteMessage',
      messageParams: { name: search.name },
      confirmKey: 'common.delete',
      danger: true
    }).pipe(
      filter(confirmed => !!confirmed && !this.isSearchBusy(search.id)),
      switchMap(() => {
        this.removingIds.add(search.id);
        this.changes.markForCheck();
        return this.offerService.deleteSearch(search.id);
      }),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: () => {
        this.removingIds.delete(search.id);
        this.searches = this.searches.filter(item => item.id !== search.id);
        this.alerts.refresh();
        this.changes.markForCheck();
      },
      error: () => {
        this.removingIds.delete(search.id);
        this.notifications.error('offers.savedSearches.errors.delete');
        this.changes.markForCheck();
      }
    });
  }
}

/** Where the browser remembers that the suggestions were closed, so they no longer open by themselves. */
const SUGGESTIONS_CLOSED_KEY = 'indezy-offer-suggestions-closed';

function suggestionsClosed(): boolean {
  try {
    return localStorage.getItem(SUGGESTIONS_CLOSED_KEY) === 'true';
  } catch {
    return false;
  }
}

function rememberSuggestionsClosed(closed: boolean): void {
  try {
    if (closed) {
      localStorage.setItem(SUGGESTIONS_CLOSED_KEY, 'true');
    } else {
      localStorage.removeItem(SUGGESTIONS_CLOSED_KEY);
    }
  } catch {
    // Without storage, the suggestions open by themselves again next time.
  }
}
