import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, Injector, OnInit, ProviderToken, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { Router, RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { documentLanguage } from '../../../shared/locale/app-locale';

import { AiAutopilotQueue, AiDraftedFollowUp, AiPreparedOffer, AiPreparedPack } from '../../../models';
import { NotificationService } from '../../../services/notification/notification.service';
import { AiService } from '../../../services/ai/ai.service';
import { OfferService } from '../../../services/offer/offer.service';
import { ProjectService } from '../../../services/project/project.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { ClientEmailDialogComponent, ClientEmailDialogData } from '../../../shared/components/client-email-dialog/client-email-dialog.component';
import { catchError, filter, map, of, switchMap, tap } from 'rxjs';
import { CopyService } from '../../../shared/services/copy.service';
import { countKey } from '../../../shared/utils/count-key';

/** How many prepared offers the dashboard lists. */
export const PREPARED_SHOWN = 5;

/**
 * **Prepared for you** (docs/features.md#daily-autopilot): when the daily autopilot run is on, what it triaged in the
 * last day, those worth applying to first, each opening its offer; and the answers drafted, by it or the inbox watcher.
 */
@Component({
  selector: 'app-autopilot-queue',
  imports: [RouterLink, MatButtonModule, MatIconModule, TranslateModule],
  template: `
    @if (queue && (triaged.length || drafts.length || packs.length)) {
      <section class="autopilot" id="autopilot" data-autopilot-queue aria-labelledby="autopilot-title">
        <h3 id="autopilot-title"><mat-icon aria-hidden="true">auto_awesome</mat-icon>{{ 'dashboard.autopilot.title' | translate }}</h3>
        <p data-autopilot-summary>{{ (queue.on ? 'dashboard.autopilot.summary' : countKey('dashboard.autopilot.summaryDrafts', drafts.length)) |
          translate:{ count: triaged.length, fit: fit, drafts: drafts.length, packs: packs.length } }}</p>
        <ul>
          @for (offer of shown; track offer.offerId) {
            <li [attr.data-autopilot-offer]="offer.offerId" [class.fit]="offer.goodFit">
              <a [routerLink]="['/offers', offer.offerId]">{{ offer.title }}@if (offer.company) { · {{ offer.company }} }</a>
              <span class="verdict">{{ offer.verdict }}</span>
              @if (offer.dealBreakers.length) {
                <span class="breakers">{{ offer.dealBreakers.join(' · ') }}</span>
              }
            </li>
          }
        </ul>
        @if (packs.length) {
          <ul class="drafts">
            @for (pack of packs; track pack.id) {
              <li [attr.data-autopilot-pack]="pack.id">
                <details>
                  <summary>{{ 'dashboard.autopilot.packFor' | translate:{ title: pack.title } }}@if (pack.company) { · {{ pack.company }} }</summary>
                  @if (pack.subject) {
                    <p class="subject">{{ pack.subject }}</p>
                  }
                  <p class="body">{{ pack.message }}</p>
                  @if (pack.screening.length) {
                    <ul class="screening">
                      @for (line of pack.screening; track $index) {
                        <li>{{ line }}</li>
                      }
                    </ul>
                  }
                  @if (pack.rate) {
                    <p class="rate" data-autopilot-pack-rate>{{ 'dashboard.autopilot.rate' | translate:{ rate: pack.rate } }}</p>
                  }
                </details>
                <div class="actions">
                  <button mat-flat-button color="primary" type="button" (click)="addPackToPipeline(pack)" [disabled]="importingPacks.has(pack.id)"
                    [attr.data-autopilot-pack-add]="pack.id">{{ 'dashboard.autopilot.addPackToPipeline' | translate }}</button>
                  <button mat-button type="button" (click)="copyPack(pack)" data-autopilot-pack-copy>{{ 'dashboard.autopilot.copy' | translate }}</button>
                  <a mat-button [routerLink]="['/offers', pack.offerId]">{{ 'dashboard.autopilot.openOffer' | translate }}</a>
                  <button mat-button type="button" (click)="dismissPack(pack)" [disabled]="dismissingPacks.has(pack.id)" data-autopilot-pack-dismiss>{{ 'dashboard.autopilot.dismiss' | translate }}</button>
                </div>
              </li>
            }
          </ul>
        }
        @if (drafts.length) {
          <ul class="drafts">
            @for (draft of drafts; track draft.id) {
              <li [attr.data-autopilot-draft]="draft.id">
                <details>
                  <summary>{{ (draft.answer ? 'dashboard.autopilot.answerFor' : 'dashboard.autopilot.draftFor') | translate:{ contact: draft.contact } }}@if (draft.company) { · {{ draft.company }} }</summary>
                  @if (draft.subject) {
                    <p class="subject">{{ draft.subject }}</p>
                  }
                  <p class="body">{{ draft.body }}</p>
                </details>
                <div class="actions">
                  <button mat-flat-button color="primary" type="button" (click)="send(draft)" [disabled]="sending.has(draft.id)"
                    [attr.data-autopilot-send]="draft.id">{{ 'dashboard.autopilot.send' | translate }}</button>
                  <button mat-stroked-button type="button" (click)="editAndSend(draft)" [disabled]="sending.has(draft.id)"
                    [attr.data-autopilot-edit]="draft.id">{{ 'dashboard.autopilot.editAndSend' | translate }}</button>
                  <button mat-button type="button" (click)="copy(draft)" data-autopilot-copy>{{ 'dashboard.autopilot.copy' | translate }}</button>
                  @if (draft.projectId) {
                    <a mat-button [routerLink]="['/projects', draft.projectId]">{{ 'dashboard.autopilot.openOpportunity' | translate }}</a>
                  }
                  <button mat-button type="button" (click)="dismiss(draft)" [disabled]="dismissingDrafts.has(draft.id)" data-autopilot-dismiss>{{ 'dashboard.autopilot.dismiss' | translate }}</button>
                </div>
              </li>
            }
          </ul>
        }
      </section>
    }
  `,
  styles: [`
    .autopilot {
      margin: 0 0 16px;
      padding: 16px 20px;
      border: 1px solid var(--app-border);
      border-radius: var(--app-radius);
      background: var(--app-surface);
      box-shadow: var(--app-card-shadow);

      h3 {
        display: flex;
        gap: 8px;
        align-items: center;
        margin: 0 0 8px;
        font-size: 0.9375rem;
        font-weight: 600;

        mat-icon {
          width: 20px;
          height: 20px;
          font-size: 20px;
          color: var(--app-link);
        }
      }

      p {
        margin: 0 0 8px;
        color: var(--app-text-muted);
      }

      ul {
        margin: 0;
        padding: 0;
        list-style: none;
      }

      li {
        display: flex;
        flex-direction: column;
        gap: 2px;
        padding: 6px 0;
        border-top: 1px solid var(--app-border);
      }

      li.fit a {
        font-weight: 600;
      }

      a {
        color: var(--app-link);
      }

      .verdict,
      .breakers {
        font-size: 0.875rem;
      }

      .breakers {
        color: var(--app-danger);
      }

      .drafts {
        margin-top: 8px;
      }

      summary {
        cursor: pointer;
      }

      .subject {
        margin: 8px 0 0;
        font-weight: 600;
        color: inherit;
      }

      .body {
        margin: 4px 0 0;
        white-space: pre-line;
        overflow-wrap: anywhere;
        color: inherit;
      }

      .screening {
        margin: 4px 0 0;
        padding-left: 20px;
        list-style: disc;
        font-size: 0.875rem;
      }

      .screening li {
        display: list-item;
        padding: 0;
        border: none;
      }

      .rate {
        margin: 4px 0 0;
        color: inherit;
      }

      .actions {
        display: flex;
        flex-wrap: wrap;
        gap: 4px;
      }
    }
  `],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class AutopilotQueueComponent implements OnInit {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;

  private readonly ai = inject(AiService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly copier = inject(CopyService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly dialog = inject(MatDialog);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly destroyRef = inject(DestroyRef);

  /** The drafts being sent, their button disabled meanwhile. */
  readonly sending = new Set<number>();
  /** The packs currently being imported into the pipeline. */
  readonly importingPacks = new Set<number>();
  readonly dismissingPacks = new Set<number>();

  private optionalService<T>(token: ProviderToken<T>): T | null {
    try {
      return this.injector.get(token);
    } catch {
      return null;
    }
  }

  queue: AiAutopilotQueue | null = null;

  ngOnInit(): void {
    this.ai.autopilot().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: queue => {
        this.queue = Array.isArray(queue?.offers) ? queue : null;
        this.changes.markForCheck();
      },
      error: () => undefined
    });
  }

  /** How many are worth applying to. */
  get fit(): number {
    return this.triaged.filter(offer => offer.goodFit).length;
  }

  /** The offers triaged overnight, none while the autopilot is off (the inbox watcher's drafts still show). */
  get triaged(): AiPreparedOffer[] {
    return this.queue?.on ? this.queue.offers : [];
  }

  get shown(): AiPreparedOffer[] {
    return this.triaged.slice(0, PREPARED_SHOWN);
  }

  get drafts(): AiDraftedFollowUp[] {
    return this.queue?.drafts ?? [];
  }

  get packs(): AiPreparedPack[] {
    return this.queue?.on ? (this.queue.packs ?? []) : [];
  }

  /** Copies the application as it would be sent, its subject first. */
  copyPack(pack: AiPreparedPack): void {
    const text = pack.subject ? pack.subject + '\n\n' + pack.message : pack.message;
    this.copier.copy(text, 'dashboard.autopilot.copied');
  }

  /** Sets the application aside, for good. */
  dismissPack(pack: AiPreparedPack): void {
    if (this.dismissingPacks.has(pack.id)) {
      return;
    }
    const run = (): void => {
      if (this.dismissingPacks.has(pack.id)) {
        return;
      }
      this.dismissingPacks.add(pack.id);
      this.changes.markForCheck();
      this.ai.dismissPack(pack.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.dismissingPacks.delete(pack.id);
          if (this.queue) {
            this.queue = { ...this.queue, packs: this.packs.filter(kept => kept.id !== pack.id) };
          }
          this.changes.markForCheck();
        },
        error: () => {
          this.dismissingPacks.delete(pack.id);
          this.notifications.error('dashboard.autopilot.dismissError');
          this.changes.markForCheck();
        }
      });
    };
    const confirm = this.optionalService(ConfirmDialogService);
    if (!confirm) {
      run();
      return;
    }
    confirm.confirm({
      messageKey: 'dashboard.autopilot.dismissPackConfirm',
      confirmKey: 'dashboard.autopilot.dismiss',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (confirmed) {
        run();
      }
    });
  }

  /** Copies the draft as it would be sent, its subject first. */
  copy(draft: AiDraftedFollowUp): void {
    const text = draft.subject ? draft.subject + '\n\n' + draft.body : draft.body;
    this.copier.copy(text, 'dashboard.autopilot.copied');
  }

  /** Imports the offer with the pack's suggested rate, saves the pack in the opportunity's journal, and opens it. */
  addPackToPipeline(pack: AiPreparedPack): void {
    const offers = this.optionalService(OfferService);
    const projects = this.optionalService(ProjectService);
    if (!offers || this.importingPacks.has(pack.id)) {
      return;
    }
    this.importingPacks.add(pack.id);
    this.changes.markForCheck();
    const noteLines = [
      pack.subject ? `**${pack.subject}**` : '',
      pack.message,
      pack.screening.length ? pack.screening.map(line => `- ${line}`).join('\n') : '',
      pack.rate ? `${this.translate.instant('dashboard.autopilot.rate', { rate: pack.rate })}` : ''
    ].filter(Boolean).join('\n\n');
    offers.importOffer(pack.offerId, pack.rate ? { askedDailyRate: pack.rate } : undefined).pipe(
      switchMap(project => (project?.id && projects && noteLines
        ? projects.addProjectNote(project.id, noteLines).pipe(catchError(() => of(null)), map(() => project))
        : of(project))),
      switchMap(project => this.ai.dismissPack(pack.id).pipe(catchError(() => of(undefined)), map(() => project))),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: project => {
        this.importingPacks.delete(pack.id);
        if (this.queue) {
          this.queue = { ...this.queue, packs: this.packs.filter(kept => kept.id !== pack.id) };
        }
        this.notifications.success('dashboard.autopilot.packAdded');
        this.changes.markForCheck();
        if (project?.id) {
          void this.router.navigate(['/projects', project.id]);
        }
      },
      error: () => {
        this.importingPacks.delete(pack.id);
        this.notifications.error('ai.pack.addError');
        this.changes.markForCheck();
      }
    });
  }

  /**
   * Sends the draft from Indezy via POST /ai/autopilot/drafts/{id}/send (enforcing sentAt & 409 double-send protection).
   */
  send(draft: AiDraftedFollowUp): void {
    if (this.sending.has(draft.id)) {
      return;
    }
    this.confirm.confirm({ titleKey: 'dashboard.autopilot.sendTitle', messageKey: 'dashboard.autopilot.sendMessage',
      messageParams: { contact: draft.contact }, confirmKey: 'dashboard.autopilot.send' }).pipe(
      filter(Boolean),
      tap(() => {
        this.sending.add(draft.id);
        this.changes.markForCheck();
      }),
      switchMap(() => this.ai.sendDraft(draft.id, {
        subject: draft.subject ?? '',
        body: draft.body,
        track: false,
        copy: false,
        language: documentLanguage(this.translate)
      })),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: () => {
        this.sending.delete(draft.id);
        if (this.queue) {
          this.queue = { ...this.queue, drafts: this.drafts.filter(kept => kept.id !== draft.id) };
        }
        this.notifications.success('dashboard.autopilot.sent', undefined, { contact: draft.contact });
        this.changes.markForCheck();
      },
      error: (err: HttpErrorResponse) => {
        this.sending.delete(draft.id);
        if (err?.status === 409 && this.queue) {
          this.queue = { ...this.queue, drafts: this.drafts.filter(kept => kept.id !== draft.id) };
          this.notifications.error('dashboard.autopilot.alreadySent');
        } else {
          this.notifications.error('dashboard.autopilot.sendError');
        }
        this.changes.markForCheck();
      }
    });
  }

  /** Opens the prefilled email dialog so the user can edit the AI draft before sending it. */
  editAndSend(draft: AiDraftedFollowUp): void {
    const data: ClientEmailDialogData = {
      title: this.translate.instant('dashboard.autopilot.editAndSendTitle', { contact: draft.contact }),
      contactId: draft.contactId,
      projectId: draft.projectId ?? null,
      language: documentLanguage(this.translate),
      write: () => ({ subject: draft.subject ?? '', body: draft.body }),
      deliver: (_contactId, { subject, body, language }) => this.ai.sendDraft(draft.id, { subject, body, track: false, copy: true, language })
    };
    this.dialog.open<ClientEmailDialogComponent, ClientEmailDialogData, unknown>(ClientEmailDialogComponent,
      { data, width: '640px', maxWidth: '95vw', autoFocus: 'first-tabbable' })
      .afterClosed().pipe(takeUntilDestroyed(this.destroyRef)).subscribe(sent => {
        if (sent && this.queue) {
          this.queue = { ...this.queue, drafts: this.drafts.filter(kept => kept.id !== draft.id) };
          this.changes.markForCheck();
        }
      });
  }

  readonly dismissingDrafts = new Set<number>();

  /** Sets the draft aside, for good. */
  dismiss(draft: AiDraftedFollowUp): void {
    if (this.dismissingDrafts.has(draft.id)) {
      return;
    }
    this.confirm.confirm({
      messageKey: 'dashboard.autopilot.dismissConfirm',
      confirmKey: 'dashboard.autopilot.dismiss',
      danger: true
    }).pipe(
      filter(Boolean),
      tap(() => {
        this.dismissingDrafts.add(draft.id);
        this.changes.markForCheck();
      }),
      switchMap(() => this.ai.dismissDraft(draft.id)),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: () => {
        this.dismissingDrafts.delete(draft.id);
        if (this.queue) {
          this.queue = { ...this.queue, drafts: this.drafts.filter(kept => kept.id !== draft.id) };
        }
        this.changes.markForCheck();
      },
      error: () => {
        this.dismissingDrafts.delete(draft.id);
        this.notifications.error('dashboard.autopilot.dismissError');
        this.changes.markForCheck();
      }
    });
  }
}
