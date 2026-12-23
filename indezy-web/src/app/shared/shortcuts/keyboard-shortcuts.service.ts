import { Injectable, inject } from '@angular/core';
import { DOCUMENT } from '@angular/common';
import { Router } from '@angular/router';
import { MatDialog } from '@angular/material/dialog';
import { BehaviorSubject, filter } from 'rxjs';
import { AuthService } from '../../services/auth/auth.service';
import { ShortcutHelpComponent } from './shortcut-help.component';
import { NotificationService } from '../../services/notification/notification.service';
import { TranslateService } from '@ngx-translate/core';

/**
 * Open dialogs, menus and selection panels, which Material renders in the CDK overlay. A list of chips or options shown
 * in the page itself (a filter's `mat-chip-listbox`) is not one.
 */
const OPEN_PANELS = ['dialog', 'menu', 'listbox'].map(role => `.cdk-overlay-container [role="${role}"]`).join(', ');

@Injectable({ providedIn: 'root' })
export class KeyboardShortcutsService {
  private readonly document = inject(DOCUMENT);
  private readonly router = inject(Router);
  private readonly auth = inject(AuthService);
  private readonly dialog = inject(MatDialog);
  private readonly notifications = inject(NotificationService);
  private readonly translate = inject(TranslateService);
  private readonly searchRequests = new BehaviorSubject(false);
  readonly focusProjectSearch$ = this.searchRequests.pipe(filter(Boolean));

  acknowledgeSearchFocus(): void { this.searchRequests.next(false); }

  handle(event: KeyboardEvent): void {
    if (event.repeat || event.isComposing || event.defaultPrevented || !this.auth.isAuthenticated()) { return; }
    const key = KeyboardShortcutsService.shortcutKey(event);
    if ((event.ctrlKey || event.metaKey) && !event.altKey && !event.shiftKey && key === 'k') {
      if (this.document.querySelector(OPEN_PANELS)) { return; }
      event.preventDefault();
      void this.openSearch();
      return;
    }
    if (!event.altKey || !event.shiftKey || event.ctrlKey || event.metaKey) { return; }
    const target = event.target instanceof Element ? event.target : null;
    if (target?.closest('input, textarea, select, [contenteditable]:not([contenteditable="false"]), [role="textbox"], [role="combobox"]')
        || this.document.querySelector(OPEN_PANELS)) { return; }

    switch (key) {
      case 'n':
        event.preventDefault();
        void this.router.navigate(['/projects/new']);
        break;
      case 'f': {
        event.preventDefault();
        const searchInput = this.findPageSearchInput();
        if (searchInput) {
          searchInput.focus();
          searchInput.select();
        } else {
          void this.router.navigate(['/projects']).then(() => this.searchRequests.next(true));
        }
        break;
      }
      case 'm': {
        const button = this.document.querySelector<HTMLButtonElement>('[data-project-status]');
        const projectId = target?.closest('[data-project-id]')?.getAttribute('data-project-id');
        if (button && !button.disabled) {
          event.preventDefault();
          button.focus();
          button.click();
        } else if (projectId && /^[1-9]\d*$/.test(projectId)) {
          event.preventDefault();
          void this.router.navigate(['/projects', projectId], { queryParams: { focus: 'status' } });
        }
        break;
      }
      case 's':
        event.preventDefault();
        void this.openSearch();
        break;
      case 'v':
        event.preventDefault();
        void this.openVoiceCapture();
        break;
      case 'h':
        event.preventDefault();
        this.openHelp();
        break;
    }
  }

  /**
   * Resolves the shortcut letter across layouts (e.g. French AZERTY where physical `M` has `code === 'Semicolon'`
   * but `key === 'M'`), falling back to `event.code` when `event.key` is a dead/symbol char (macOS Option+Shift) or empty.
   */
  private static shortcutKey(event: KeyboardEvent): string | null {
    const k = event.key?.toLowerCase();
    if (k && /^[a-z]$/.test(k)) {
      return k;
    }
    const code = event.code ?? '';
    return code.startsWith('Key') && code.length === 4 ? code.slice(3).toLowerCase() : null;
  }

  private findPageSearchInput(): HTMLInputElement | null {
    const candidates = this.document.querySelectorAll<HTMLInputElement>(
      'input[type="search"], input[data-search-input], .filters-card input[matInput][type="text"], .filters-card input[matInput]:not([type])'
    );
    for (const input of Array.from(candidates)) {
      if (!input.disabled && input.offsetParent !== null) {
        return input;
      }
    }
    return null;
  }

  /** The search through the whole workspace, at the top of the screen. */
  openSearch(): Promise<void> {
    // Loaded on first use: the dialog and what it needs stay out of the app's first download.
    return import('../../components/global-search/global-search-dialog.component').then(({ GlobalSearchDialogComponent }) => {
      this.dialog.open(GlobalSearchDialogComponent, {
        width: '640px', maxWidth: '95vw', position: { top: '10vh' }, autoFocus: 'first-tabbable', panelClass: 'global-search-panel',
        // A dialog without a title of its own: named for screen readers by what it searches.
        ariaLabel: this.translate.instant('globalSearch.label')
      });
    // Offline, or after a release whose files replaced this one's: said, rather than nothing happening.
    }, () => this.notifications.error('shortcuts.searchUnavailable'));
  }

  /** Dictate or paste a quick recruiter note and save it into CRM records. */
  openVoiceCapture(): Promise<void> {
    return import('../../components/voice-capture/voice-capture-dialog.component').then(({ VoiceCaptureDialogComponent }) => {
      this.dialog.open(VoiceCaptureDialogComponent, {
        width: '680px', maxWidth: '95vw', autoFocus: 'first-tabbable'
      });
    }, () => this.notifications.error('voiceCapture.parseError'));
  }

  openHelp(): void {
    this.dialog.open(ShortcutHelpComponent, { width: '560px', maxWidth: '95vw' });
  }
}
