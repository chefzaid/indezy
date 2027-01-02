import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, Injector, OnInit, ProviderToken, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { TranslateModule, TranslateService } from '@ngx-translate/core';

import { AiAutopilotQueue, AiDraftedFollowUp, AiPreparedOffer, AiPreparedPack } from '../../../models';
import { NotificationService } from '../../../services/notification/notification.service';
import { AiService } from '../../../services/ai/ai.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { CopyService } from '../../../shared/services/copy.service';
import { countKey } from '../../../shared/utils/count-key';
import {
  AutopilotActionsHost,
  runAddAutopilotPackToPipeline,
  runDismissAutopilotDraft,
  runDismissAutopilotPack,
  runEditAndSendAutopilotDraft,
  runSendAutopilotDraft
} from './autopilot-queue-actions.helper';

/** How many prepared offers the dashboard lists. */
export const PREPARED_SHOWN = 5;

/**
 * **Prepared for you** (docs/features.md#daily-autopilot): when the daily autopilot run is on, what it triaged in the
 * last day, those worth applying to first, each opening its offer; and the answers drafted, by it or the inbox watcher.
 */
@Component({
  selector: 'app-autopilot-queue',
  imports: [RouterLink, MatButtonModule, MatIconModule, TranslateModule],
  templateUrl: './autopilot-queue.component.html',
  styleUrl: './autopilot-queue.component.scss',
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
  readonly dismissingDrafts = new Set<number>();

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

  private actionsHost(): AutopilotActionsHost {
    const component = this;
    return {
      ai: this.ai,
      changes: this.changes,
      notifications: this.notifications,
      confirm: this.confirm,
      dialog: this.dialog,
      translate: this.translate,
      router: this.router,
      destroyRef: this.destroyRef,
      sending: this.sending,
      importingPacks: this.importingPacks,
      dismissingPacks: this.dismissingPacks,
      dismissingDrafts: this.dismissingDrafts,
      get queue(): AiAutopilotQueue | null { return component.queue; },
      set queue(value: AiAutopilotQueue | null) { component.queue = value; },
      get packs(): AiPreparedPack[] { return component.packs; },
      get drafts(): AiDraftedFollowUp[] { return component.drafts; },
      optionalService: <T>(token: ProviderToken<T>): T | null => this.optionalService(token)
    };
  }

  /** Copies the application as it would be sent, its subject first. */
  copyPack(pack: AiPreparedPack): void {
    const text = pack.subject ? pack.subject + '\n\n' + pack.message : pack.message;
    this.copier.copy(text, 'dashboard.autopilot.copied');
  }

  /** Sets the application aside, for good. */
  dismissPack(pack: AiPreparedPack): void {
    runDismissAutopilotPack(this.actionsHost(), pack);
  }

  /** Copies the draft as it would be sent, its subject first. */
  copy(draft: AiDraftedFollowUp): void {
    const text = draft.subject ? draft.subject + '\n\n' + draft.body : draft.body;
    this.copier.copy(text, 'dashboard.autopilot.copied');
  }

  /** Imports the offer with the pack's suggested rate, saves the pack in the opportunity's journal, and opens it. */
  addPackToPipeline(pack: AiPreparedPack): void {
    runAddAutopilotPackToPipeline(this.actionsHost(), pack);
  }

  /** Sends the draft from Indezy via POST /ai/autopilot/drafts/{id}/send (enforcing sentAt & 409 double-send protection). */
  send(draft: AiDraftedFollowUp): void {
    runSendAutopilotDraft(this.actionsHost(), draft);
  }

  /** Opens the prefilled email dialog so the user can edit the AI draft before sending it. */
  editAndSend(draft: AiDraftedFollowUp): void {
    runEditAndSendAutopilotDraft(this.actionsHost(), draft);
  }

  /** Sets the draft aside, for good. */
  dismiss(draft: AiDraftedFollowUp): void {
    runDismissAutopilotDraft(this.actionsHost(), draft);
  }
}
