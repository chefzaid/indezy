import { DestroyRef, ElementRef, afterNextRender, inject } from '@angular/core';

/**
 * For a bar held at the top or the bottom of the page as it scrolls: what the keyboard reaches scrolls into view beside it,
 * never under it (WCAG 2.4.11), the page keeping that much room on that side, in step with the bar's height (which
 * changes with the screen's width). Called in the bar's constructor; the room goes with the bar.
 */
export function keepScrollRoom(side: 'top' | 'bottom'): void {
  const host = inject(ElementRef<HTMLElement>).nativeElement as HTMLElement;
  const destroyRef = inject(DestroyRef);
  afterNextRender(() => {
    const page = host.closest<HTMLElement>('.app-main-content');
    if (!page || typeof ResizeObserver === 'undefined') {
      return;
    }
    const property = side === 'top' ? 'scrollPaddingTop' : 'scrollPaddingBottom';
    // Its height, the gap it is held at from the edge (its sticky offset) and a little air.
    const observer = new ResizeObserver(() =>
      page.style[property] = `${host.offsetHeight + (parseFloat(getComputedStyle(host)[side]) || 0) + 8}px`);
    observer.observe(host);
    destroyRef.onDestroy(() => {
      observer.disconnect();
      page.style[property] = '';
    });
  });
}
