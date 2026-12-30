import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { TranslateModule } from '@ngx-translate/core';
import { Subscription, catchError, debounceTime, distinctUntilChanged, map, of, switchMap, tap } from 'rxjs';

import { GlobalSearchResult, SearchHit } from '../../models/search.models';
import { GlobalSearchService } from '../../services/search/global-search.service';
import { AiService } from '../../services/ai/ai.service';
import { AiSearchHit } from '../../models/ai.models';
import { TextPart, highlight } from '../../shared/utils/highlight';
import { countKey } from '../../shared/utils/count-key';

export const MIN_QUERY = 2;
type Kind = keyof GlobalSearchResult;

/** A hit as shown: where it leads, under which heading. */
export interface SearchOption {
  kind: Kind;
  hit: SearchHit;
  link: (string | number)[];
  queryParams?: Record<string, string>;
}

function expenseMonthParams(hit: SearchHit): Record<string, string> | undefined {
  const match = /\b(\d{4}-\d{2})\b/.exec(hit.subtitle ?? '');
  return match ? { month: match[1] } : undefined;
}

const KINDS: { kind: Kind; icon: string; link: (hit: SearchHit) => (string | number)[]; queryParams?: (hit: SearchHit) => Record<string, string> | undefined }[] = [
  { kind: 'projects', icon: 'work', link: hit => ['/projects', hit.id] },
  { kind: 'clients', icon: 'business', link: hit => ['/clients', hit.id] },
  { kind: 'contacts', icon: 'person', link: hit => ['/contacts', hit.id] },
  { kind: 'notes', icon: 'sticky_note_2', link: hit => ['/projects', hit.projectId ?? hit.id] },
  { kind: 'invoices', icon: 'receipt_long', link: () => ['/invoices'], queryParams: hit => hit.title ? { q: hit.title } : undefined },
  { kind: 'quotes', icon: 'request_quote', link: () => ['/quotes'], queryParams: hit => hit.title ? { q: hit.title } : undefined },
  { kind: 'expenses', icon: 'receipt', link: () => ['/expenses'], queryParams: expenseMonthParams },
  { kind: 'sources', icon: 'source', link: () => ['/sources'], queryParams: hit => hit.title ? { q: hit.title } : undefined },
  { kind: 'purchaseOrders', icon: 'assignment', link: hit => hit.projectId ? ['/projects', hit.projectId] : ['/projects'] },
  { kind: 'trainings', icon: 'school', link: () => ['/documents'] },
  { kind: 'documents', icon: 'folder_shared', link: () => ['/documents'] },
  { kind: 'interactions', icon: 'history', link: hit => ['/contacts', hit.id] },
  { kind: 'cvProfiles', icon: 'description', link: () => ['/profile'], queryParams: () => ({ tab: 'cv' }) },
  { kind: 'emailTemplates', icon: 'mail', link: () => ['/profile'], queryParams: () => ({ tab: 'emails' }) },
  { kind: 'members', icon: 'diversity_3', link: hit => ['/m', hit.handle ?? ''] },
  { kind: 'posts', icon: 'forum', link: hit => ['/network/posts', hit.id] },
  { kind: 'messages', icon: 'chat', link: hit => ['/network/messages', hit.id] },
  { kind: 'communities', icon: 'groups', link: hit => ['/network/communities', hit.handle ?? ''] },
  { kind: 'events', icon: 'event', link: hit => ['/network/events', hit.id] },
  { kind: 'ideas', icon: 'lightbulb', link: hit => ['/network/ideas', hit.id] }
];

/**
 * Searches the whole workspace from anywhere (Alt + Shift + S or the toolbar's search button): opportunities, clients,
 * contacts and journal notes, with the words found highlighted. The arrow keys move through the results and Enter
 * opens one.
 */
@Component({
  selector: 'app-global-search-dialog',
  imports: [ReactiveFormsModule, MatButtonModule, MatDialogModule, MatIconModule, MatProgressBarModule, TranslateModule],
  templateUrl: './global-search-dialog.component.html',
  styleUrls: ['./global-search-dialog.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class GlobalSearchDialogComponent implements OnInit {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;

  private readonly searchService = inject(GlobalSearchService);
  private readonly ai = inject(AiService);
  private readonly router = inject(Router);
  private readonly dialogRef = inject(MatDialogRef<GlobalSearchDialogComponent>);
  private readonly destroyRef = inject(DestroyRef);

  readonly kinds = KINDS;
  readonly query = new FormControl('', { nonNullable: true });
  result: GlobalSearchResult | null = null;
  options: SearchOption[] = [];
  active = 0;
  loading = false;
  failed = false;
  /** Whether the AI can answer, so the search by meaning is offered. */
  aiAvailable = false;
  /** What the search by meaning found for the question asked; null before it is asked. */
  aiHits: AiSearchHit[] | null = null;
  aiQuery = '';
  aiLoading = false;
  aiFailed = false;

  ngOnInit(): void {
    this.ai.status().pipe(catchError(() => of(null)), takeUntilDestroyed(this.destroyRef))
      .subscribe(status => this.aiAvailable = !!status?.available);
    this.query.valueChanges.pipe(
      map(value => value.trim()),
      debounceTime(200),
      distinctUntilChanged(),
      tap(() => this.failed = false),
      switchMap(value => {
        if (value.length < MIN_QUERY) {
          return of(null);
        }
        this.loading = true;
        return this.searchService.search(value).pipe(catchError(() => {
          this.failed = true;
          return of(null);
        }));
      }),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe(result => {
      this.loading = false;
      this.result = result;
      this.options = result ? KINDS.flatMap(({ kind, link, queryParams }) => (result[kind] ?? []).map(hit => ({
        kind, hit, link: link(hit), queryParams: queryParams?.(hit)
      }))) : [];
      this.active = 0;
    });
  }

  get empty(): boolean {
    return !!this.result && this.options.length === 0;
  }

  optionsOf(kind: Kind): SearchOption[] {
    return this.options.filter(option => option.kind === kind);
  }

  indexOf(option: SearchOption): number {
    return this.options.indexOf(option);
  }

  parts(text: string | undefined): TextPart[] {
    return highlight(text, this.query.value);
  }

  onKeydown(event: KeyboardEvent): void {
    if (!this.options.length) {
      return;
    }
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      event.preventDefault();
      const step = event.key === 'ArrowDown' ? 1 : -1;
      this.active = (this.active + step + this.options.length) % this.options.length;
      document.getElementById(`global-search-option-${this.active}`)?.scrollIntoView({ block: 'nearest' });
    } else if (event.key === 'Enter') {
      event.preventDefault();
      this.open(this.options[this.active]);
    }
  }

  private aiSub?: Subscription;
  private aiPendingQuery: string | null = null;

  /** Asks the AI which opportunities and notes answer the question typed, by its meaning. */
  searchByMeaning(): void {
    const question = this.query.value.trim();
    if (question.length < MIN_QUERY || (this.aiLoading && this.aiPendingQuery === question)) {
      return;
    }
    this.aiSub?.unsubscribe();
    this.aiLoading = true;
    this.aiPendingQuery = question;
    this.aiFailed = false;
    this.aiSub = this.ai.search(question).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: hits => {
        this.aiHits = hits;
        this.aiQuery = question;
        this.aiLoading = false;
        this.aiPendingQuery = null;
      },
      error: () => {
        this.aiFailed = true;
        this.aiLoading = false;
        this.aiPendingQuery = null;
      }
    });
  }

  openHit(hit: AiSearchHit): void {
    this.dialogRef.close();
    if (hit.projectId) {
      void this.router.navigate(['/projects', hit.projectId]);
    } else if (hit.contactId) {
      void this.router.navigate(['/contacts', hit.contactId]);
    } else if (hit.clientId) {
      void this.router.navigate(['/clients', hit.clientId]);
    }
  }

  open(option: SearchOption): void {
    this.dialogRef.close();
    if (option.queryParams) {
      void this.router.navigate(option.link, { queryParams: option.queryParams });
    } else {
      void this.router.navigate(option.link);
    }
  }
}
