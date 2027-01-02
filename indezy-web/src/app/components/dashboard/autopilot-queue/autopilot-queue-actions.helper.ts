import { ChangeDetectorRef, DestroyRef, ProviderToken } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { Router } from '@angular/router';
import { MatDialog } from '@angular/material/dialog';
import { TranslateService } from '@ngx-translate/core';
import { catchError, filter, map, of, switchMap, tap } from 'rxjs';

import { AiAutopilotQueue, AiDraftedFollowUp, AiPreparedPack } from '../../../models';
import { AiService } from '../../../services/ai/ai.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { OfferService } from '../../../services/offer/offer.service';
import { ProjectService } from '../../../services/project/project.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { ClientEmailDialogComponent, ClientEmailDialogData } from '../../../shared/components/client-email-dialog/client-email-dialog.component';
import { documentLanguage } from '../../../shared/locale/app-locale';

export interface AutopilotActionsHost {
  readonly ai: AiService;
  readonly changes: ChangeDetectorRef;
  readonly notifications: NotificationService;
  readonly confirm: ConfirmDialogService;
  readonly dialog: MatDialog;
  readonly translate: TranslateService;
  readonly router: Router;
  readonly destroyRef: DestroyRef;
  readonly sending: Set<number>;
  readonly importingPacks: Set<number>;
  readonly dismissingPacks: Set<number>;
  readonly dismissingDrafts: Set<number>;
  queue: AiAutopilotQueue | null;
  readonly packs: AiPreparedPack[];
  readonly drafts: AiDraftedFollowUp[];
  optionalService: <T>(token: ProviderToken<T>) => T | null;
}

/** Dismisses a prepared application pack after optional confirmation. */
export function runDismissAutopilotPack(host: AutopilotActionsHost, pack: AiPreparedPack): void {
  if (host.dismissingPacks.has(pack.id)) {
    return;
  }
  const run = (): void => {
    if (host.dismissingPacks.has(pack.id)) {
      return;
    }
    host.dismissingPacks.add(pack.id);
    host.changes.markForCheck();
    host.ai.dismissPack(pack.id).pipe(takeUntilDestroyed(host.destroyRef)).subscribe({
      next: () => {
        host.dismissingPacks.delete(pack.id);
        if (host.queue) {
          host.queue = { ...host.queue, packs: host.packs.filter(kept => kept.id !== pack.id) };
        }
        host.changes.markForCheck();
      },
      error: () => {
        host.dismissingPacks.delete(pack.id);
        host.notifications.error('dashboard.autopilot.dismissError');
        host.changes.markForCheck();
      }
    });
  };
  const confirm = host.optionalService(ConfirmDialogService);
  if (!confirm) {
    run();
    return;
  }
  confirm.confirm({
    messageKey: 'dashboard.autopilot.dismissPackConfirm',
    confirmKey: 'dashboard.autopilot.dismiss',
    danger: true
  }).pipe(takeUntilDestroyed(host.destroyRef)).subscribe(confirmed => {
    if (confirmed) {
      run();
    }
  });
}

/** Imports a prepared pack's offer into the pipeline, attaches its note, dismisses the pack, and navigates. */
export function runAddAutopilotPackToPipeline(host: AutopilotActionsHost, pack: AiPreparedPack): void {
  const offers = host.optionalService(OfferService);
  const projects = host.optionalService(ProjectService);
  if (!offers || host.importingPacks.has(pack.id)) {
    return;
  }
  host.importingPacks.add(pack.id);
  host.changes.markForCheck();
  const noteLines = [
    pack.subject ? `**${pack.subject}**` : '',
    pack.message,
    pack.screening.length ? pack.screening.map(line => `- ${line}`).join('\n') : '',
    pack.rate ? `${host.translate.instant('dashboard.autopilot.rate', { rate: pack.rate })}` : ''
  ].filter(Boolean).join('\n\n');
  offers.importOffer(pack.offerId, pack.rate ? { askedDailyRate: pack.rate } : undefined).pipe(
    switchMap(project => (project?.id && projects && noteLines
      ? projects.addProjectNote(project.id, noteLines).pipe(catchError(() => of(null)), map(() => project))
      : of(project))),
    switchMap(project => host.ai.dismissPack(pack.id).pipe(catchError(() => of(undefined)), map(() => project))),
    takeUntilDestroyed(host.destroyRef)
  ).subscribe({
    next: project => {
      host.importingPacks.delete(pack.id);
      if (host.queue) {
        host.queue = { ...host.queue, packs: host.packs.filter(kept => kept.id !== pack.id) };
      }
      host.notifications.success('dashboard.autopilot.packAdded');
      host.changes.markForCheck();
      if (project?.id) {
        void host.router.navigate(['/projects', project.id]);
      }
    },
    error: () => {
      host.importingPacks.delete(pack.id);
      host.notifications.error('ai.pack.addError');
      host.changes.markForCheck();
    }
  });
}

/** Confirms and sends a drafted follow-up email with 409 double-send handling. */
export function runSendAutopilotDraft(host: AutopilotActionsHost, draft: AiDraftedFollowUp): void {
  if (host.sending.has(draft.id)) {
    return;
  }
  host.confirm.confirm({
    titleKey: 'dashboard.autopilot.sendTitle',
    messageKey: 'dashboard.autopilot.sendMessage',
    messageParams: { contact: draft.contact },
    confirmKey: 'dashboard.autopilot.send'
  }).pipe(
    filter(Boolean),
    tap(() => {
      host.sending.add(draft.id);
      host.changes.markForCheck();
    }),
    switchMap(() => host.ai.sendDraft(draft.id, {
      subject: draft.subject ?? '',
      body: draft.body,
      track: false,
      copy: false,
      language: documentLanguage(host.translate)
    })),
    takeUntilDestroyed(host.destroyRef)
  ).subscribe({
    next: () => {
      host.sending.delete(draft.id);
      if (host.queue) {
        host.queue = { ...host.queue, drafts: host.drafts.filter(kept => kept.id !== draft.id) };
      }
      host.notifications.success('dashboard.autopilot.sent', undefined, { contact: draft.contact });
      host.changes.markForCheck();
    },
    error: (err: HttpErrorResponse) => {
      host.sending.delete(draft.id);
      if (err?.status === 409 && host.queue) {
        host.queue = { ...host.queue, drafts: host.drafts.filter(kept => kept.id !== draft.id) };
        host.notifications.error('dashboard.autopilot.alreadySent');
      } else {
        host.notifications.error('dashboard.autopilot.sendError');
      }
      host.changes.markForCheck();
    }
  });
}

/** Opens the prefilled client email dialog so the user can edit a drafted follow-up before sending. */
export function runEditAndSendAutopilotDraft(host: AutopilotActionsHost, draft: AiDraftedFollowUp): void {
  const data: ClientEmailDialogData = {
    title: host.translate.instant('dashboard.autopilot.editAndSendTitle', { contact: draft.contact }),
    contactId: draft.contactId,
    projectId: draft.projectId ?? null,
    language: documentLanguage(host.translate),
    write: () => ({ subject: draft.subject ?? '', body: draft.body }),
    deliver: (_contactId, { subject, body, language }) => host.ai.sendDraft(draft.id, { subject, body, track: false, copy: true, language })
  };
  host.dialog.open<ClientEmailDialogComponent, ClientEmailDialogData, unknown>(ClientEmailDialogComponent,
    { data, width: '640px', maxWidth: '95vw', autoFocus: 'first-tabbable' })
    .afterClosed().pipe(takeUntilDestroyed(host.destroyRef)).subscribe(sent => {
      if (sent && host.queue) {
        host.queue = { ...host.queue, drafts: host.drafts.filter(kept => kept.id !== draft.id) };
        host.changes.markForCheck();
      }
    });
}

/** Confirms and dismisses a drafted follow-up permanently. */
export function runDismissAutopilotDraft(host: AutopilotActionsHost, draft: AiDraftedFollowUp): void {
  if (host.dismissingDrafts.has(draft.id)) {
    return;
  }
  host.confirm.confirm({
    messageKey: 'dashboard.autopilot.dismissConfirm',
    confirmKey: 'dashboard.autopilot.dismiss',
    danger: true
  }).pipe(
    filter(Boolean),
    tap(() => {
      host.dismissingDrafts.add(draft.id);
      host.changes.markForCheck();
    }),
    switchMap(() => host.ai.dismissDraft(draft.id)),
    takeUntilDestroyed(host.destroyRef)
  ).subscribe({
    next: () => {
      host.dismissingDrafts.delete(draft.id);
      if (host.queue) {
        host.queue = { ...host.queue, drafts: host.drafts.filter(kept => kept.id !== draft.id) };
      }
      host.changes.markForCheck();
    },
    error: () => {
      host.dismissingDrafts.delete(draft.id);
      host.notifications.error('dashboard.autopilot.dismissError');
      host.changes.markForCheck();
    }
  });
}
