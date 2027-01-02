import { DestroyRef } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { AbstractControl } from '@angular/forms';
import { HttpErrorResponse } from '@angular/common/http';
import { CdkDragDrop, moveItemInArray } from '@angular/cdk/drag-drop';
import { Subscription, forkJoin, map, of, switchMap } from 'rxjs';

import { BillingIdentity, BlockStyle, BodyBlock, USUAL_BLOCK_STYLE } from '../../../models';
import { BillingService, PreviewPage } from '../../../services/billing/billing.service';
import { NotificationService } from '../../../services/notification/notification.service';

export interface BillingZoneSelection {
  name: 'footer' | 'footerCenter' | 'footerRight' | 'pageHeaderLeft' | 'pageHeaderRight';
  input: HTMLInputElement | null;
}

export interface BillingPreviewHost {
  readonly billing: BillingService;
  readonly notifications: NotificationService;
  readonly destroyRef: DestroyRef;
  readonly formDisabled: boolean;
  readonly formInvalid: boolean;
  readonly formValid: boolean;
  readonly destroyed: boolean;
  readonly maxPages: number;
  previewing: boolean;
  previewQuote: boolean | null;
  previewPending: boolean;
  previewPages: number;
  previewUrls: string[];
  previewSub?: Subscription;
  markAllAsTouched: () => void;
  formIdentity: () => BillingIdentity;
  revokePreview: () => void;
}

export interface BillingSaveHost {
  readonly billing: BillingService;
  readonly notifications: NotificationService;
  readonly destroyRef: DestroyRef;
  readonly formDisabled: boolean;
  readonly formInvalid: boolean;
  readonly accentTooPale: boolean;
  readonly quoteAccentTooPale: boolean;
  readonly assetBusy?: boolean;
  saving: boolean;
  markAllAsTouched: () => void;
  formIdentity: () => BillingIdentity;
  show: (identity: BillingIdentity) => void;
  reload?: () => void;
  emitUserMutated: () => void;
}

/** Inserts a placeholder at the last focused zone's caret and repositions the caret after it. */
export function insertZonePlaceholder(control: AbstractControl<string | null>, input: HTMLInputElement | null, placeholder: string): void {
  const value: string = control.value ?? '';
  const start = input?.selectionStart ?? value.length;
  const end = input?.selectionEnd ?? value.length;
  const next = (value.slice(0, start) + placeholder + value.slice(end)).slice(0, 200);
  control.setValue(next);
  control.markAsDirty();
  if (input) {
    const caret = Math.min(start + placeholder.length, next.length);
    input.focus();
    input.setSelectionRange(caret, caret);
  }
}

/** Reorders body blocks after a CDK drag-and-drop, returning null when the index did not change. */
export function reorderBodyBlocks(blocks: BodyBlock[], event: CdkDragDrop<unknown>): BodyBlock[] | null {
  if (event.previousIndex === event.currentIndex) {
    return null;
  }
  const next = [...blocks];
  moveItemInArray(next, event.previousIndex, event.currentIndex);
  return next;
}

/** Swaps one body block with its neighbor, returning null when already at the boundary. */
export function moveBodyBlock(blocks: BodyBlock[], index: number, delta: number): BodyBlock[] | null {
  const to = index + delta;
  if (to < 0 || to >= blocks.length) {
    return null;
  }
  const next = [...blocks];
  [next[index], next[to]] = [next[to], next[index]];
  return next;
}

/** Resolves a block's effective style, falling back to the default for that block. */
export function resolveBlockStyle(blockStyles: Partial<Record<BodyBlock, BlockStyle>>, block: BodyBlock): BlockStyle {
  return blockStyles[block] ?? (block === 'SIGNATURE' ? { ...USUAL_BLOCK_STYLE, align: 'RIGHT' } : USUAL_BLOCK_STYLE);
}

/** Saves the billing identity with 409 optimistic-lock reload handling. */
export function runSaveBillingIdentity(host: BillingSaveHost): void {
  if (host.formDisabled || host.assetBusy) {
    return;
  }
  if (host.formInvalid || host.saving || host.accentTooPale || host.quoteAccentTooPale) {
    host.markAllAsTouched();
    return;
  }
  const identity = host.formIdentity();
  host.saving = true;
  host.billing.saveIdentity(identity).pipe(takeUntilDestroyed(host.destroyRef)).subscribe({
    next: saved => {
      host.show(saved);
      host.saving = false;
      host.emitUserMutated();
      host.notifications.success('profile.billing.saved');
    },
    error: (error: unknown) => {
      host.saving = false;
      if (error instanceof HttpErrorResponse && error.status === 409 && typeof host.notifications.errorWithAction === 'function') {
        host.notifications.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
          .pipe(takeUntilDestroyed(host.destroyRef))
          .subscribe(() => {
            if (host.reload) {
              host.reload();
              return;
            }
            host.billing.identity().pipe(takeUntilDestroyed(host.destroyRef)).subscribe({
              next: refreshed => host.show(refreshed),
              error: () => undefined
            });
          });
        return;
      }
      host.notifications.error('profile.billing.saveError');
    }
  });
}

/** Renders a multi-page invoice or quote preview, revoking previous object URLs cleanly. */
export function runBillingStylePreview(host: BillingPreviewHost, quote = false): void {
  if (host.formDisabled || host.formInvalid) {
    host.markAllAsTouched();
    return;
  }
  host.previewing = true;
  host.previewQuote = quote;
  host.previewSub?.unsubscribe();
  const identity = host.formIdentity();
  host.previewSub = host.billing.stylePreview(identity, quote, 1).pipe(switchMap(first => {
    const more = Array.from({ length: Math.min(first.pages, host.maxPages) - 1 }, (_, index) => index + 2);
    return more.length
      ? forkJoin(more.map(page => host.billing.stylePreview(identity, quote, page))).pipe(map(rest => [first, ...rest]))
      : of([first]);
  })).subscribe({
    next: (pages: PreviewPage[]) => {
      host.previewing = false;
      if (host.destroyed) {
        return;
      }
      host.revokePreview();
      host.previewPages = pages[0].pages;
      host.previewUrls = pages.map(page => URL.createObjectURL(page.image));
      if (host.previewPending && host.previewQuote !== null && host.formValid) {
        host.previewPending = false;
        runBillingStylePreview(host, host.previewQuote);
      }
    },
    error: () => {
      host.previewing = false;
      host.previewPending = false;
      host.notifications.error('profile.billing.previewError');
    }
  });
}
