import { Injectable, inject } from '@angular/core';
import { Clipboard } from '@angular/cdk/clipboard';

import { NotificationService } from '../../services/notification/notification.service';

/** The text the browser refused to copy is said so, to be copied by hand: otherwise the button seems to do nothing. */
export const COPY_ERROR_KEY = 'common.copyError';

/** Copies a text and says so, or says it could not be copied (see docs/features.md#support-requests). */
@Injectable({ providedIn: 'root' })
export class CopyService {
  private readonly clipboard = inject(Clipboard);
  private readonly notifications = inject(NotificationService);

  /** Whether the text was copied; either way, a message says what happened. */
  copy(text: string, copiedKey: string, failedKey = COPY_ERROR_KEY): boolean {
    const copied = this.clipboard.copy(text);
    if (copied) {
      this.notifications.success(copiedKey);
    } else {
      this.notifications.error(failedKey);
    }
    return copied;
  }
}
