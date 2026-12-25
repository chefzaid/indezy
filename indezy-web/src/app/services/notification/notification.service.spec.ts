import { TestBed } from '@angular/core/testing';
import { MatSnackBar, MatSnackBarRef, TextOnlySnackBar } from '@angular/material/snack-bar';
import { Router, provideRouter } from '@angular/router';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Subject } from 'rxjs';
import { NotificationService } from './notification.service';

describe('NotificationService', () => {
  let snackBar: jasmine.SpyObj<MatSnackBar>;
  let service: NotificationService;
  let action: Subject<void>;

  beforeEach(() => {
    // A subject per test: a toast left from an earlier one must not act on this one's injector.
    action = new Subject<void>();
    snackBar = jasmine.createSpyObj('MatSnackBar', ['open']);
    snackBar.open.and.returnValue({ onAction: () => action.asObservable() } as MatSnackBarRef<TextOnlySnackBar>);
    TestBed.configureTestingModule({ imports: [TranslateModule.forRoot()], providers: [provideRouter([]), { provide: MatSnackBar, useValue: snackBar }] });
    TestBed.inject(TranslateService).setTranslation('en', { saved: 'Saved {{count}}', undo: 'Undo', close: 'Close', common: { close: 'Close' } });
    TestBed.inject(TranslateService).use('en');
    service = TestBed.inject(NotificationService);
  });

  it('translates the message and styles it by kind', () => {
    service.success('saved', 4000, { count: 2 });
    service.error('saved');
    service.info('saved');
    service.errorText('Server text');

    expect(snackBar.open.calls.argsFor(0)).toEqual(['Saved 2', 'Close', { duration: 4000, panelClass: ['success-snackbar'] }]);
    // An error stays longer, offering Report.
    expect(snackBar.open.calls.argsFor(1)[2]).toEqual({ duration: 6000, panelClass: ['error-snackbar'] });
    expect(snackBar.open.calls.argsFor(2)[2]).toEqual({ duration: 3000, panelClass: ['info-snackbar'] });
    expect(snackBar.open.calls.argsFor(3)[0]).toBe('Server text');
  });

  it('tells a session ended, holding back the errors of the requests it refused for a moment', () => {
    jasmine.clock().install();
    jasmine.clock().mockDate(new Date(2026, 10, 30, 4, 0, 0));
    try {
      service.sessionEnded();
      service.error('errors.loadingClient');
      service.errorText('Server text');
      expect(snackBar.open).toHaveBeenCalledTimes(1);
      expect(snackBar.open.calls.argsFor(0)[2]).toEqual({ duration: 5000, panelClass: ['error-snackbar'] });

      jasmine.clock().tick(5001);
      service.error('errors.loadingClient');
      expect(snackBar.open).toHaveBeenCalledTimes(2);

      // Released (the member signs in again), the next error shows at once.
      service.sessionEnded();
      service.release();
      service.errorText('Invalid email or password');
      expect(snackBar.open).toHaveBeenCalledTimes(4);
    } finally {
      jasmine.clock().uninstall();
    }
  });

  it('offers an action and tells when it is chosen', () => {
    let chosen = 0;
    service.successWithAction('saved', 'undo', 8000, { count: 3 }).subscribe(() => chosen++);

    expect(snackBar.open).toHaveBeenCalledWith('Saved 3', 'Undo', { duration: 8000, panelClass: ['success-snackbar'] });
    action.next();
    expect(chosen).toBe(1);
  });

  it('opens a request to support about an error on Report', () => {
    const navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    service.errorText('Server text');
    expect(snackBar.open.calls.mostRecent().args[1]).toBe('support.report');
    action.next();
    expect(navigate).toHaveBeenCalledWith(['/support'], { queryParams: jasmine.objectContaining({ kind: 'PROBLEM', error: 'Server text' }) });
  });

  it('shows an error on a page open without an account without Report, and server text as a success', () => {
    const page = location.pathname;
    for (const publicPath of ['/p/jane-doe', '/calculateur-tjm', '/en/tjm-calculator', '/verificateur-facturx', '/en/facturx-checker', '/mission-portal/tok']) {
      history.replaceState(history.state, '', publicPath);
      try {
        service.errorText('Server text');
        // Report would lead to the sign-in page: the error closes as any other.
        expect(snackBar.open.calls.mostRecent().args).toEqual(['Server text', 'Close', { duration: 3000, panelClass: ['error-snackbar'] }]);
      } finally {
        history.replaceState(history.state, '', page);
      }
    }
    service.successText('Imported');
    expect(snackBar.open.calls.mostRecent().args).toEqual(['Imported', 'Close', { duration: 3000, panelClass: ['success-snackbar'] }]);
  });

  it('offers errorWithAction and suppresses it during the sessionEnded quiet window', () => {
    let triggered = 0;
    service.errorWithAction('saved', 'undo', undefined, { count: 1 }).subscribe(() => triggered++);
    expect(snackBar.open).toHaveBeenCalledWith('Saved 1', 'Undo', { duration: 6000, panelClass: ['error-snackbar'] });
    action.next();
    expect(triggered).toBe(1);

    // Default duration on successWithAction
    service.successWithAction('saved', 'undo').subscribe();
    expect(snackBar.open.calls.mostRecent().args[2]).toEqual({ duration: 3000, panelClass: ['success-snackbar'] });

    // Quiet window returns EMPTY without opening snackbar
    snackBar.open.calls.reset();
    service.sessionEnded();
    snackBar.open.calls.reset();
    let quietEmitted = false;
    service.errorWithAction('saved', 'undo').subscribe(() => quietEmitted = true);
    expect(snackBar.open).not.toHaveBeenCalled();
    expect(quietEmitted).toBeFalse();
    service.release();

    // Default duration on success()
    service.success('saved');
    expect(snackBar.open.calls.mostRecent().args[2]).toEqual({ duration: 3000, panelClass: ['success-snackbar'] });
  });
});
