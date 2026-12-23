import { Component, inject } from '@angular/core';
import { MatDialogModule } from '@angular/material/dialog';
import { MatButtonModule } from '@angular/material/button';
import { TranslateModule } from '@ngx-translate/core';
import { CapabilitiesService } from '../../services/admin/capabilities.service';

@Component({
  selector: 'app-shortcut-help',
  imports: [MatDialogModule, MatButtonModule, TranslateModule],
  template: `
    <h2 mat-dialog-title>{{ 'shortcuts.title' | translate }}</h2>
    <mat-dialog-content>
      <dl>
        @for (entry of entries; track entry.key) {
          <div>
            <dt>
              <kbd>Alt + Shift + {{ entry.key }}</kbd>
              @if (entry.alias) {
                <span class="or">/</span> <kbd>{{ entry.alias }}</kbd>
              }
            </dt>
            <dd>{{ entry.label | translate }}</dd>
          </div>
        }
      </dl>
      <p>{{ 'shortcuts.typingHint' | translate }}</p>
      @if (offerFeedEnabled) {
        <h3>{{ 'shortcuts.feedTitle' | translate }}</h3>
        <dl data-feed-shortcuts>
          @for (entry of feedEntries; track entry.label) {
            <div><dt><kbd>{{ entry.keys }}</kbd></dt><dd>{{ entry.label | translate }}</dd></div>
          }
        </dl>
        <p>{{ 'shortcuts.feedHint' | translate }}</p>
      }
      @if (socialNetworkEnabled) {
        <h3>{{ 'shortcuts.messagesTitle' | translate }}</h3>
        <dl data-message-shortcuts>
          @for (entry of messageEntries; track entry.label) {
            <div><dt><kbd>{{ entry.keys }}</kbd></dt><dd>{{ entry.label | translate }}</dd></div>
          }
        </dl>
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button mat-dialog-close>{{ 'common.close' | translate }}</button>
    </mat-dialog-actions>
  `,
  styles: `
    dl { margin: 0; }
    dl div { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 20px; padding: 10px 0; border-bottom: 1px solid var(--app-border); }
    dl div:last-child { border-bottom: none; }
    dt { min-width: 170px; display: flex; flex-wrap: wrap; align-items: center; gap: 4px; }
    dd { flex: 1; min-width: 180px; margin: 0; }
    kbd { display: inline-block; padding: 2px 7px; border: 1px solid var(--app-border); border-radius: 6px; background: var(--app-subtle);
      font-family: var(--app-font-mono); font-size: .8125rem; line-height: 1.4; }
    .or { color: var(--app-text-muted); font-size: .8125rem; }
    p { color: var(--app-text-muted); margin-top: 20px; }
    h3 { margin: 24px 0 4px; font-size: 1rem; }
  `
})
export class ShortcutHelpComponent {
  private readonly capabilities = inject(CapabilitiesService, { optional: true });

  get offerFeedEnabled(): boolean {
    return this.capabilities?.snapshot().features.OFFER_FEED !== false;
  }

  get socialNetworkEnabled(): boolean {
    return this.capabilities?.snapshot().features.SOCIAL_NETWORK === true;
  }

  readonly entries: { key: string; label: string; alias?: string }[] = [
    { key: 'N', label: 'shortcuts.newProject' },
    { key: 'F', label: 'shortcuts.search' },
    { key: 'S', label: 'shortcuts.globalSearch', alias: 'Ctrl / ⌘ + K' },
    { key: 'V', label: 'shortcuts.voiceCapture' },
    { key: 'M', label: 'shortcuts.move' },
    { key: 'H', label: 'shortcuts.help' }
  ];

  /** Single keys of the offer feed, active while one of its offers has the focus. */
  readonly feedEntries = [
    { keys: 'J / K', label: 'shortcuts.feed.move' },
    { keys: 'O', label: 'shortcuts.feed.open' },
    { keys: 'S', label: 'shortcuts.feed.save' },
    { keys: 'H', label: 'shortcuts.feed.hide' },
    { keys: 'A', label: 'shortcuts.feed.add' },
    { keys: 'D', label: 'shortcuts.feed.details' },
    { keys: 'N', label: 'shortcuts.feed.note' },
    { keys: 'X', label: 'shortcuts.feed.select' }
  ];

  /** Shortcuts active inside direct and group message threads. */
  readonly messageEntries = [
    { keys: 'Enter', label: 'shortcuts.messages.send' },
    { keys: 'Shift + Enter', label: 'shortcuts.messages.newline' },
    { keys: 'Escape', label: 'shortcuts.messages.cancel' }
  ];
}
