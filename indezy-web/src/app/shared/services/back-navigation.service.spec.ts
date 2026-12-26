import { TestBed } from '@angular/core/testing';
import { Location } from '@angular/common';
import { NavigationCancel, NavigationEnd, NavigationError, NavigationStart, Router, provideRouter } from '@angular/router';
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

  it('navigates by url when given a string fallback', () => {
    const navigateByUrl = jasmine.createSpy('navigateByUrl').and.resolveTo(true);
    (router as unknown as { navigateByUrl: jasmine.Spy }).navigateByUrl = navigateByUrl;
    visit(1, '/network/saved');

    service.back('/network');

    expect(navigateByUrl).toHaveBeenCalledWith('/network');
  });

  it('pops history in leaveForm when returning to the page that opened the form, otherwise replaces the form URL', () => {
    visit(1, '/clients/5?tab=projects');
    visit(2, '/projects/42');
    visit(3, '/projects/42/edit');

    service.leaveForm(['/projects', 42], '/projects/42');
    expect(location.back).toHaveBeenCalledTimes(1);
    expect(router.navigate).not.toHaveBeenCalled();

    service.leaveForm(['/projects', 99], '/projects/99');
    expect(router.navigate).toHaveBeenCalledWith(['/projects', 99], { replaceUrl: true });
    expect(service.hasStarted).toBeTrue();
  });

  it('clears history on auth routes so Back never returns to /login after sign-in', () => {
    visit(1, '/login?returnUrl=/dashboard');
    visit(2, '/dashboard');

    expect(service.canGoBack).toBeFalse();
    expect(service.previousUrl).toBeNull();

    visit(3, '/projects');
    expect(service.canGoBack).toBeTrue();
    expect(service.previousUrl).toBe('/dashboard');
  });

  it('resets pending state on cancel/error, handles unknown popstate IDs, and clears stack on reset()', () => {
    visit(1, '/projects');
    events.next(new NavigationStart(2, '/clients', 'imperative', null));
    events.next(new NavigationCancel(2, '/clients', 'guard'));
    events.next(new NavigationStart(3, '/broken', 'imperative', null));
    events.next(new NavigationError(3, '/broken', new Error('fail')));
    expect(service.canGoBack).toBeFalse();

    // popstate with an unknown navigationId appends cleanly instead of crashing
    visit(4, '/invoices', { popstateTo: 999 });
    expect(service.canGoBack).toBeTrue();
    expect(service.previousUrl).toBe('/projects');

    service.reset();
    expect(service.canGoBack).toBeFalse();
    expect(service.previousUrl).toBeNull();

    // NavigationStart with undefined trigger defaults to 'imperative'
    const startNoTrigger = new NavigationStart(10, '/dashboard');
    (startNoTrigger as unknown as { navigationTrigger?: string }).navigationTrigger = undefined;
    events.next(startNoTrigger);
    events.next(new NavigationEnd(10, '/dashboard', '/dashboard'));
    expect(service.canGoBack).toBeFalse();
  });
});
