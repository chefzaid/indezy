import { inject } from '@angular/core';
import { MatDialogRef } from '@angular/material/dialog';
import { exhaustMap, filter, merge, of, takeUntil } from 'rxjs';

import { ConfirmDialogService } from '../services/confirm-dialog.service';

/**
 * A dialog holding a form: a click beside it or Escape closes it at once while nothing was typed in it, and asks first
 * once something was (the same question as leaving a page, {@link unsavedChangesGuard}); its own buttons close it as
 * before. Called from the dialog's constructor, where `inject` works; a dialog shown inline, or given a stand-in for a
 * dialog reference, is left as it is.
 */
export function askBeforeClosing<R = unknown>(
  dialog: MatDialogRef<unknown, R> | null | undefined,
  changed: () => boolean,
  result?: () => R
): void {
  if (!(dialog instanceof MatDialogRef)) {
    return;
  }
  const confirm = inject(ConfirmDialogService);
  dialog.disableClose = true;
  merge(dialog.backdropClick(), dialog.keydownEvents().pipe(filter(event => event.key === 'Escape' && !event.defaultPrevented)))
    .pipe(
      exhaustMap(() => changed() ? confirm.confirm({ titleKey: 'unsaved.title', messageKey: 'unsaved.dialogMessage', confirmKey: 'unsaved.leave',
        cancelKey: 'unsaved.stay', danger: true }) : of(true)),
      filter(leave => leave === true),
      takeUntil(dialog.afterClosed())
    )
    .subscribe(() => dialog.close(result?.()));
}
