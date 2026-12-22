import { Injectable, inject } from '@angular/core';
import { MatDialog, MatDialogRef } from '@angular/material/dialog';
import { NotificationService } from '../../services/notification/notification.service';
import { HelpTopic } from './help-topics';

/** What the help panel opens on: an article, and the section to scroll to if any. */
export interface HelpPanelData {
  slug: string;
  section?: HelpTopic['section'];
}

/** Opens the help panel at the side, loaded on first use to keep it out of the first page's download. */
@Injectable({ providedIn: 'root' })
export class HelpPanelService {
  private readonly dialog = inject(MatDialog);
  private readonly notifications = inject(NotificationService, { optional: true });
  private activeRef: MatDialogRef<unknown> | null = null;

  /** The panel on the article explaining the page at {@code url}. */
  openForPage(url: string): Promise<void> {
    return import('./help-panel.component')
      .then(({ helpArticleFor }) => this.open({ slug: helpArticleFor(url).slug }))
      .catch(() => { this.notifications?.error('help.loadError'); });
  }

  /** The panel on an article, scrolled to one of its sections when given. Replaces any open panel so panels never stack. */
  open(data: HelpPanelData): Promise<void> {
    return import('./help-panel.component').then(({ HelpPanelComponent }) => {
      this.activeRef?.close();
      const ref = this.dialog.open(HelpPanelComponent, { data, position: { right: '0', top: '0' }, height: '100dvh', width: '480px',
        maxWidth: '100vw', panelClass: 'help-panel-dialog', autoFocus: 'dialog' });
      this.activeRef = ref ?? null;
      ref?.afterClosed?.().subscribe(() => {
        if (this.activeRef === ref) {
          this.activeRef = null;
        }
      });
    }).catch(() => { this.notifications?.error('help.loadError'); });
  }
}
