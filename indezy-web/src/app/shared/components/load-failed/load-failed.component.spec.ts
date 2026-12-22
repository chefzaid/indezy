import { TestBed } from '@angular/core/testing';
import { TranslateModule } from '@ngx-translate/core';

import { LoadFailedComponent } from './load-failed.component';

describe('LoadFailedComponent', () => {
  it('says the page could not be loaded and offers to try again', () => {
    TestBed.configureTestingModule({ imports: [LoadFailedComponent, TranslateModule.forRoot()] });
    const fixture = TestBed.createComponent(LoadFailedComponent);
    let retried = 0;
    fixture.componentInstance.retry.subscribe(() => retried++);
    fixture.detectChanges();
    const element = fixture.nativeElement as HTMLElement;

    expect(element.querySelector('h2')?.textContent).toBe('common.loadFailedTitle');
    expect(element.querySelector('p')?.textContent).toBe('common.loadFailedMessage');
    fixture.componentRef.setInput('messageKey', 'errors.loadingClient');
    fixture.detectChanges();
    expect(element.querySelector('p')?.textContent).toBe('errors.loadingClient');
    expect(element.querySelector('mat-icon')?.getAttribute('aria-hidden')).toBe('true');
    element.querySelector('button')?.click();
    expect(retried).toBe(1);
  });
});
