import { ChangeDetectionStrategy, Component, DestroyRef, ElementRef, Input, afterNextRender, inject } from '@angular/core';
import { AsyncPipe } from '@angular/common';
import { RouterLink, RouterLinkActive } from '@angular/router';
import { MatIconModule } from '@angular/material/icon';
import { TranslateModule } from '@ngx-translate/core';

import { NetworkNoticesService } from '../../../services/network/network-notices.service';
import { NetworkBackComponent } from '../back/network-back.component';
import { NetworkSearchComponent } from '../search/network-search.component';

/**
 * The network's sections, at the top of each of its pages: its search, then a row of tabs (Home, Messages, Members,
 * Communities, Notifications, with what is unread), the one open marked, so that a section is one click away from any other. A page
 * reached from another (a post, a tag, a member) opens the row with **Back**. The reader's own page, with their saved
 * posts and drafts, is the card beside the feed.
 */
@Component({
  selector: 'app-network-nav',
  imports: [AsyncPipe, RouterLink, RouterLinkActive, MatIconModule, TranslateModule, NetworkBackComponent, NetworkSearchComponent],
  templateUrl: './network-nav.component.html',
  styleUrls: ['./network-nav.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class NetworkNavComponent {
  readonly unread$ = inject(NetworkNoticesService).unread$;
  readonly unreadMessages$ = inject(NetworkNoticesService).messages$;

  /** Opens the row with Back, on a page reached from another. */
  @Input() back = false;

  constructor() {
    const host = inject(ElementRef<HTMLElement>).nativeElement as HTMLElement;
    const destroyRef = inject(DestroyRef);
    // Held at the top as the page scrolls: what the keyboard reaches scrolls into view below it, never under it (WCAG
    // 2.4.11), the page keeping room for the row's own height, which changes with the screen's width.
    afterNextRender(() => {
      const page = host.closest<HTMLElement>('.app-main-content');
      if (!page || typeof ResizeObserver === 'undefined') {
        return;
      }
      const observer = new ResizeObserver(() => page.style.scrollPaddingTop = `${host.offsetHeight + 8}px`);
      observer.observe(host);
      destroyRef.onDestroy(() => {
        observer.disconnect();
        page.style.scrollPaddingTop = '';
      });
    });
  }
}
