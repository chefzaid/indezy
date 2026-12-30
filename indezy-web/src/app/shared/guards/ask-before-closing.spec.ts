import { Component, inject } from '@angular/core';
import { TestBed, fakeAsync, flush } from '@angular/core/testing';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { MatDialog, MatDialogRef } from '@angular/material/dialog';
import { OverlayContainer } from '@angular/cdk/overlay';
import { of } from 'rxjs';

import { ConfirmDialogService } from '../services/confirm-dialog.service';
import { askBeforeClosing } from './ask-before-closing';

@Component({ selector: 'app-typed-dialog', imports: [ReactiveFormsModule], template: '<input [formControl]="note">' })
class TypedDialogComponent {
  readonly note = new FormControl('');
  applied = false;
  private readonly dialogRef = inject(MatDialogRef<TypedDialogComponent, boolean>);

  constructor() {
    askBeforeClosing(this.dialogRef, () => this.note.dirty, () => this.applied);
  }
}

describe('askBeforeClosing', () => {
  let confirm: jasmine.SpyObj<ConfirmDialogService>;
  let overlay: HTMLElement;

  beforeEach(() => {
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    TestBed.configureTestingModule({ providers: [{ provide: ConfirmDialogService, useValue: confirm },
      { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }] });
    overlay = TestBed.inject(OverlayContainer).getContainerElement();
  });

  function open(): { ref: MatDialogRef<TypedDialogComponent>; closed: () => boolean } {
    const ref = TestBed.inject(MatDialog).open(TypedDialogComponent);
    let closed = false;
    ref.afterClosed().subscribe(() => closed = true);
    return { ref, closed: () => closed };
  }

  function clickBeside(): void {
    (overlay.querySelector('.cdk-overlay-backdrop') as HTMLElement).click();
  }

  function escape(): void {
    overlay.querySelector('mat-dialog-container')!.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
  }

  it('closes at once while nothing was typed', fakeAsync(() => {
    const { closed } = open();
    flush();
    clickBeside();
    flush();
    expect(closed()).toBeTrue();
    expect(confirm.confirm).not.toHaveBeenCalled();
  }));

  it('asks once something was typed, stays when told to, and closes when told to leave', fakeAsync(() => {
    const { ref, closed } = open();
    flush();
    ref.componentInstance.note.setValue('Kafka');
    ref.componentInstance.note.markAsDirty();
    confirm.confirm.and.returnValue(of(false));
    clickBeside();
    flush();
    expect(confirm.confirm).toHaveBeenCalledWith(jasmine.objectContaining({ messageKey: 'unsaved.dialogMessage' }));
    expect(closed()).toBeFalse();

    confirm.confirm.and.returnValue(of(true));
    escape();
    flush();
    expect(closed()).toBeTrue();
  }));

  it('preserves the dialog result callback on backdrop/Escape close', fakeAsync(() => {
    const ref = TestBed.inject(MatDialog).open(TypedDialogComponent);
    let closeValue: unknown;
    ref.afterClosed().subscribe(val => closeValue = val);
    flush();
    ref.componentInstance.applied = true;
    escape();
    flush();
    expect(closeValue).toBeTrue();
  }));

  it('leaves a dialog shown inline, or with a stand-in for its reference, as it is', () => {
    expect(() => TestBed.runInInjectionContext(() => askBeforeClosing(null, () => true))).not.toThrow();
    const standIn = jasmine.createSpyObj<MatDialogRef<unknown>>('MatDialogRef', ['close']);
    TestBed.runInInjectionContext(() => askBeforeClosing(standIn, () => true));
    expect(standIn.disableClose).toBeUndefined();
  });
});
