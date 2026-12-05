import { DestroyRef, ElementRef, afterEveryRender, inject } from '@angular/core';

type Side = 'top' | 'bottom';

/** What each bar held on a page needs, the page keeping the most on each side. */
const needs = new WeakMap<HTMLElement, Map<object, { side: Side; pixels: number }>>();

function apply(page: HTMLElement): void {
  const room = { top: 0, bottom: 0 };
  needs.get(page)?.forEach(need => room[need.side] = Math.max(room[need.side], need.pixels));
  page.style.scrollPaddingTop = room.top ? `${room.top}px` : '';
  page.style.scrollPaddingBottom = room.bottom ? `${room.bottom}px` : '';
}

/**
 * For a bar held at the top or the bottom of the page as it scrolls: what the keyboard reaches scrolls into view beside it,
 * never under it (WCAG 2.4.11), the page keeping that much room on that side, in step with the bar's height (which
 * changes with the screen's width) and the gap it is held at from the edge. Called in the bar's constructor; the room
 * goes with the bar. {@code measured} picks the part of the component that is the bar, when it is not all of it.
 */
export function keepScrollRoom(side: Side, measured?: (host: HTMLElement) => HTMLElement | null): void {
  const host = inject(ElementRef<HTMLElement>).nativeElement as HTMLElement;
  const key = {};
  let page: HTMLElement | null = null;
  let observed: HTMLElement | null = null;
  let observer: ResizeObserver | null = null;
  const measure = (bar: HTMLElement): void => {
    const offset = Number.parseFloat(getComputedStyle(bar)[side]) || Number.parseFloat(getComputedStyle(host)[side]) || 0;
    needs.get(page!)!.set(key, { side, pixels: bar.offsetHeight ? bar.offsetHeight + offset + 8 : 0 });
    apply(page!);
  };
  afterEveryRender(() => {
    page ??= host.closest<HTMLElement>('.app-main-content') ?? document.querySelector<HTMLElement>('.app-main-content');
    const bar = measured ? measured(host) : host;
    if (!page || bar === observed || typeof ResizeObserver === 'undefined') {
      return;
    }
    if (!needs.has(page)) {
      needs.set(page, new Map());
    }
    observer?.disconnect();
    observed = bar;
    if (bar) {
      observer = new ResizeObserver(() => measure(bar));
      observer.observe(bar);
    } else {
      needs.get(page)!.delete(key);
      apply(page);
    }
  });
  inject(DestroyRef).onDestroy(() => {
    observer?.disconnect();
    if (page) {
      needs.get(page)?.delete(key);
      apply(page);
    }
  });
}
