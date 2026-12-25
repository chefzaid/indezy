import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { keepTallestHeight } from './keep-tallest-height';

@Component({
  selector: 'app-keep-tallest-host',
  template: '<div class="content"></div>',
  host: { style: 'display: block' }
})
class HostComponent {
  constructor() {
    keepTallestHeight();
  }
}

describe('keepTallestHeight', () => {
  // The observer reports in a frame, and the height is held in the next one.
  const frame = (): Promise<void> => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(() => setTimeout(resolve))));

  it('keeps the tallest height reached at a width, and starts over at another width', async () => {
    const fixture = TestBed.createComponent(HostComponent);
    const host = fixture.nativeElement as HTMLElement;
    const content = host.querySelector<HTMLElement>('.content')!;
    const contentHeight = async (pixels: number): Promise<void> => {
      content.style.height = `${pixels}px`;
      await frame();
    };
    host.style.width = '300px';
    document.body.appendChild(host);
    await contentHeight(100);
    expect(host.offsetHeight).toBe(100);

    await contentHeight(250);
    await contentHeight(80);
    expect(host.offsetHeight).toBe(250);

    host.style.width = '200px';
    await frame();
    expect(host.offsetHeight).toBe(80);

    fixture.destroy();
    host.remove();
  });

  it('is a safe no-op when ResizeObserver is unavailable', () => {
    const original = globalThis.ResizeObserver;
    try {
      (globalThis as unknown as { ResizeObserver: unknown }).ResizeObserver = undefined;
      const fixture = TestBed.createComponent(HostComponent);
      expect(fixture.componentInstance).toBeTruthy();
      fixture.destroy();
    } finally {
      globalThis.ResizeObserver = original;
    }
  });
});
