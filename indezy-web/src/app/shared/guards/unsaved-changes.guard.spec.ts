import { TestBed } from '@angular/core/testing';
import { ActivatedRouteSnapshot, RouterStateSnapshot } from '@angular/router';
import { Observable, firstValueFrom, isObservable, of } from 'rxjs';

import { ConfirmDialogService } from '../services/confirm-dialog.service';
import { LeavesUnsaved, unsavedChangesGuard, warnIfUnsaved } from './unsaved-changes.guard';

describe('unsavedChangesGuard', () => {
  let confirm: jasmine.SpyObj<ConfirmDialogService>;

  beforeEach(() => {
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    TestBed.configureTestingModule({ providers: [{ provide: ConfirmDialogService, useValue: confirm }] });
  });

  function leave(page: LeavesUnsaved | null): boolean | Observable<boolean> {
    return TestBed.runInInjectionContext(() => unsavedChangesGuard(page as LeavesUnsaved, {} as ActivatedRouteSnapshot,
      {} as RouterStateSnapshot, {} as RouterStateSnapshot)) as boolean | Observable<boolean>;
  }

  it('leaves a page saved or unchanged without asking', () => {
    expect(leave({ hasUnsavedChanges: () => false })).toBeTrue();
    expect(leave(null)).toBeTrue();
    expect(confirm.confirm).not.toHaveBeenCalled();
  });

  it('asks before leaving what was typed, and stays unless told to leave', async () => {
    const page = { hasUnsavedChanges: () => true };
    confirm.confirm.and.returnValue(of(false));
    const stay = leave(page);
    expect(isObservable(stay)).toBeTrue();
    expect(await firstValueFrom(stay as Observable<boolean>)).toBeFalse();
    expect(confirm.confirm).toHaveBeenCalledWith(jasmine.objectContaining({ messageKey: 'unsaved.message', confirmKey: 'unsaved.leave',
      cancelKey: 'unsaved.stay', danger: true }));

    confirm.confirm.and.returnValue(of(true));
    expect(await firstValueFrom(leave(page) as Observable<boolean>)).toBeTrue();
  });

  it("has the browser warn when the tab closes with what was typed, not otherwise", () => {
    const changed = new Event('beforeunload', { cancelable: true }) as BeforeUnloadEvent;
    warnIfUnsaved({ hasUnsavedChanges: () => true }, changed);
    expect(changed.defaultPrevented).toBeTrue();
    const saved = new Event('beforeunload', { cancelable: true }) as BeforeUnloadEvent;
    warnIfUnsaved({ hasUnsavedChanges: () => false }, saved);
    expect(saved.defaultPrevented).toBeFalse();
  });
});
