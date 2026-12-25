import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';
import { ContactImportDialogComponent, ContactImportDialogResult } from './contact-import-dialog.component';

describe('ContactImportDialogComponent', () => {
  let fixture: ComponentFixture<ContactImportDialogComponent>;
  let component: ContactImportDialogComponent;
  let dialogRefSpy: jasmine.SpyObj<MatDialogRef<ContactImportDialogComponent, string | ContactImportDialogResult>>;

  beforeEach(async () => {
    dialogRefSpy = jasmine.createSpyObj<MatDialogRef<ContactImportDialogComponent, string | ContactImportDialogResult>>('MatDialogRef', ['close']);

    await TestBed.configureTestingModule({
      imports: [ContactImportDialogComponent, TranslateModule.forRoot()],
      providers: [{ provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }, { provide: MatDialogRef, useValue: dialogRefSpy }]
    }).compileComponents();

    fixture = TestBed.createComponent(ContactImportDialogComponent);
    component = fixture.componentInstance;
  });

  it('closes with the pasted content on import', () => {
    component.content = 'First Name,Last Name\nJane,Doe';
    component.onImport();
    expect(dialogRefSpy.close).toHaveBeenCalledWith('First Name,Last Name\nJane,Doe');
  });

  it('does not close when the content is blank', () => {
    component.content = '   ';
    component.onImport();
    expect(dialogRefSpy.close).not.toHaveBeenCalled();
  });

  it('closes with no result on cancel', () => {
    component.onCancel();
    expect(dialogRefSpy.close).toHaveBeenCalledWith();
  });

  it('closes with structured company options and defaults blank city to France when enabled', async () => {
    TestBed.resetTestingModule();
    const ref = jasmine.createSpyObj<MatDialogRef<ContactImportDialogComponent, string | ContactImportDialogResult>>('MatDialogRef', ['close']);
    await TestBed.configureTestingModule({
      imports: [ContactImportDialogComponent, TranslateModule.forRoot()],
      providers: [
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: MatDialogRef, useValue: ref },
        { provide: MAT_DIALOG_DATA, useValue: { showCompanyOptions: true } }
      ]
    }).compileComponents();
    const comp = TestBed.createComponent(ContactImportDialogComponent).componentInstance;
    comp.content = 'Jane,Doe';
    comp.newClientsFinal = false;
    comp.defaultCity = ' Lyon ';
    comp.onImport();
    expect(ref.close).toHaveBeenCalledWith({ content: 'Jane,Doe', newClientsFinal: false, defaultCity: 'Lyon' });

    comp.defaultCity = '   ';
    comp.onImport();
    expect(ref.close).toHaveBeenCalledWith({ content: 'Jane,Doe', newClientsFinal: false, defaultCity: 'France' });
  });
});
