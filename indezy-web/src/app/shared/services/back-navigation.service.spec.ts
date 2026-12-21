import { TestBed } from '@angular/core/testing';
import { Location } from '@angular/common';
import { NavigationEnd, NavigationStart, Router, provideRouter } from '@angular/router';
import { Subject } from 'rxjs';
import { BackNavigationService } from './back-navigation.service';

describe('BackNavigationService', () => {
  let events: Subject<unknown>;
  let currentReplace: boolean;
  let router: { events: Subject<unknown>; navigate: jasmine.Spy; currentNavigation: () => { extras: { replaceUrl?: boolean } } | null };
  let location: jasmine.SpyObj<Location>;
  let service: BackNavigationService;

  beforeEach(() => {
    events = new Subject();
    currentReplace = false;
    router = {
      events,
      navigate: jasmine.createSpy('navigate').and.resolveTo(true),
      currentNavigation: () => ({ extras: { replaceUrl: currentReplace } })
    };
    location = jasmine.createSpyObj('Location', ['back']);
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: Router, useValue: router },
        { provide: Location, useValue: location }
      ]
    });
    service = TestBed.inject(BackNavigationService);
    service.start();
    // Calling start twice subscribes once.
    service.start();
  });

  function visit(id: number, url: string, options: { replace?: boolean; popstateTo?: number } = {}): void {
    currentReplace = !!options.replace;
    const trigger = options.popstateTo !== undefined ? 'popstate' : 'imperative';
    const restored = options.popstateTo !== undefined ? { navigationId: options.popstateTo } : null;
    events.next(new NavigationStart(id, url, trigger, restored));
    events.next(new NavigationEnd(id, url, url));
  }

  it('falls back when opened directly with no previous page', () => {
    visit(1, '/contacts/12');
    expect(service.canGoBack).toBeFalse();
    expect(service.previousUrl).toBeNull();

    service.back(['/contacts']);

    expect(location.back).not.toHaveBeenCalled();
    expect(router.navigate).toHaveBeenCalledWith(['/contacts']);
  });

  it('goes back in history when arriving from another page', () => {
    visit(1, '/clients/5?tab=contacts');
    visit(2, '/contacts/12');

    expect(service.canGoBack).toBeTrue();
    expect(service.previousUrl).toBe('/clients/5?tab=contacts');

    service.back(['/contacts']);

    expect(location.back).toHaveBeenCalled();
    expect(router.navigate).not.toHaveBeenCalled();
  });

  it('keeps the original page behind a detail page after returning from an edit form', () => {
    visit(1, '/clients/5?tab=contacts');
    visit(2, '/contacts/12');
    visit(3, '/contacts/12/edit');
    // Returning from edit pops back to navigation 2.
    visit(4, '/contacts/12', { popstateTo: 2 });

    expect(service.canGoBack).toBeTrue();
    expect(service.previousUrl).toBe('/clients/5?tab=contacts');

    // Editing a second time and popping back still matches navigation 2.
    visit(5, '/contacts/12/edit');
    visit(6, '/contacts/12', { popstateTo: 2 });
    expect(service.previousUrl).toBe('/clients/5?tab=contacts');
  });

  it('replaces the current entry on replaceUrl so the replaced form is skipped', () => {
    visit(1, '/contacts');
    visit(2, '/contacts/new');
    visit(3, '/contacts/12', { replace: true });

    expect(service.canGoBack).toBeTrue();
    expect(service.previousUrl).toBe('/contacts');
  });

  it('does not leave the app after popping back to the first page opened directly', () => {
    visit(1, '/contacts/12');
    visit(2, '/contacts/12/edit');
    visit(3, '/contacts/12', { popstateTo: 1 });

    expect(service.canGoBack).toBeFalse();
    service.back(['/contacts']);
    expect(location.back).not.toHaveBeenCalled();
    expect(router.navigate).toHaveBeenCalledWith(['/contacts']);
  });
});
