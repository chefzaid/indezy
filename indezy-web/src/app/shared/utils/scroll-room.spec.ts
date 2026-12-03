import { ChangeDetectionStrategy, Component, Input } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { keepScrollRoom } from './scroll-room';

@Component({ selector: 'app-held-bar', template: '<div style="height: 40px"></div>', styles: ':host { display: block; position: sticky; bottom: 16px }',
  changeDetection: ChangeDetectionStrategy.OnPush })
class HeldBarComponent {
  constructor() {
    keepScrollRoom('bottom');
  }
}

/** A corner held over every page from outside it, of which only the head counts, and only while it shows. */
@Component({ selector: 'app-corner', template: '@if (shown) {<div class="head" style="height: 30px"></div>}<div style="height: 200px"></div>',
  changeDetection: ChangeDetectionStrategy.Default })
class CornerComponent {
  @Input() shown = true;

  constructor() {
    keepScrollRoom('bottom', host => host.querySelector<HTMLElement>('.head'));
  }
}

@Component({ selector: 'app-page', imports: [HeldBarComponent, CornerComponent],
  template: '<div class="app-main-content">@if (shown) {<app-held-bar></app-held-bar>}</div>@if (corner) {<app-corner [shown]="head"></app-corner>}',
  changeDetection: ChangeDetectionStrategy.Default })
class PageComponent {
  shown = true;
  corner = false;
  head = true;
}

const settled = () => new Promise(resolve => setTimeout(resolve, 50));

describe('keepScrollRoom', () => {
  let fixture: ReturnType<typeof TestBed.createComponent<PageComponent>>;
  let page: HTMLElement;

  beforeEach(() => {
    fixture = TestBed.createComponent(PageComponent);
    document.body.appendChild(fixture.nativeElement);
  });

  afterEach(() => fixture.nativeElement.remove());

  const start = async (corner: boolean, shown = true) => {
    fixture.componentInstance.corner = corner;
    fixture.componentInstance.shown = shown;
    fixture.detectChanges();
    page = fixture.nativeElement.querySelector('.app-main-content') as HTMLElement;
    await settled();
  };

  it('keeps the page room for the bar, its offset and a little air, while it is there', async () => {
    await start(false);
    // 40 pixels of bar, held 16 above the edge, 8 of air.
    expect(page.style.scrollPaddingBottom).toBe('64px');

    fixture.componentInstance.shown = false;
    fixture.detectChanges();
    expect(page.style.scrollPaddingBottom).toBe('');
  });

  it('measures the part of a corner held from outside the page that is the bar, while it shows', async () => {
    await start(true, false);
    // 30 pixels of head on the edge, 8 of air: the rest of the corner does not count.
    expect(page.style.scrollPaddingBottom).toBe('38px');

    fixture.componentInstance.head = false;
    fixture.detectChanges();
    await settled();
    expect(page.style.scrollPaddingBottom).toBe('');

    fixture.componentInstance.head = true;
    fixture.detectChanges();
    await settled();
    expect(page.style.scrollPaddingBottom).toBe('38px');
  });

  it('keeps the room of the tallest bar on a side, each one leaving takes only its own', async () => {
    await start(true);
    expect(page.style.scrollPaddingBottom).toBe('64px');

    fixture.componentInstance.shown = false;
    fixture.detectChanges();
    expect(page.style.scrollPaddingBottom).toBe('38px');

    fixture.componentInstance.corner = false;
    fixture.detectChanges();
    expect(page.style.scrollPaddingBottom).toBe('');
  });
});
