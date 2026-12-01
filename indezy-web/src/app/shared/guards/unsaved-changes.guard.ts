import { InjectionToken, inject } from '@angular/core';
import { CanDeactivateFn } from '@angular/router';
import { map } from 'rxjs';

import { ConfirmDialogService } from '../services/confirm-dialog.service';

/** A page with a form that may hold what was typed and not saved yet. */
export interface LeavesUnsaved {
  hasUnsavedChanges(): boolean;
}

/**
 * A part of a page that may hold what was typed and not saved: the page queries it by this token, so the part's code
 * can still load on its own (a tab deferred until opened).
 */
export const UNSAVED_PART = new InjectionToken<LeavesUnsaved>('UnsavedPart');

/**
 * Asks before leaving a form changed and not saved (a link, the menu, Cancel, the browser's Back): leaving loses what
 * was typed. Saved, or unchanged, the page is left without a question.
 */
export const unsavedChangesGuard: CanDeactivateFn<LeavesUnsaved> = component => {
  if (!component?.hasUnsavedChanges()) {
    return true;
  }
  return inject(ConfirmDialogService).confirm({
    titleKey: 'unsaved.title', messageKey: 'unsaved.message', confirmKey: 'unsaved.leave', cancelKey: 'unsaved.stay', danger: true
  }).pipe(map(leave => leave === true));
};

/** The browser's own warning when the tab is closed or reloaded with what was typed not saved. */
export function warnIfUnsaved(page: LeavesUnsaved, event: BeforeUnloadEvent): void {
  if (page.hasUnsavedChanges()) {
    event.preventDefault();
  }
}
