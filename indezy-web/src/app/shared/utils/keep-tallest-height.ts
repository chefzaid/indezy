import { DestroyRef, ElementRef, inject } from '@angular/core';

/**
 * For a component whose content changes in place (a month, then the next): it keeps the tallest height it has reached
 * at its width, so what follows on the page keeps still. A new width starts over, the text wrapping another way.
 * Called in the component's constructor; the height is held on its host element.
 */
export function keepTallestHeight(): void {
  const host = inject(ElementRef<HTMLElement>).nativeElement as HTMLElement;
  if (typeof ResizeObserver === 'undefined') {
    return;
  }
  let width = -1;
  let tallest = 0;
  let frame = 0;
  const hold = (): void => {
    frame = 0;
    const currentWidth = Math.round(host.getBoundingClientRect().width);
    if (currentWidth !== width) {
      width = currentWidth;
      tallest = 0;
      host.style.minHeight = '';
    }
    const height = host.offsetHeight;
    if (height > tallest) {
      tallest = height;
      host.style.minHeight = `${height}px`;
    }
  };
  // Held in the next frame rather than in the observer's callback, which a height set there would call again.
  const observer = new ResizeObserver(() => frame ||= requestAnimationFrame(hold));
  observer.observe(host);
  inject(DestroyRef).onDestroy(() => {
    observer.disconnect();
    cancelAnimationFrame(frame);
  });
}
