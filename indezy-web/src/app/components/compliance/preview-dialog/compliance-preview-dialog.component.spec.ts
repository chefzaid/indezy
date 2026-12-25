import { TestBed } from '@angular/core/testing';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { MAT_DIALOG_DATA } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { ComplianceDocument } from '../../../models';
import { ComplianceService } from '../../../services/compliance/compliance.service';
import { CompliancePreviewDialogComponent } from './compliance-preview-dialog.component';

describe('CompliancePreviewDialogComponent', () => {
  let compliance: jasmine.SpyObj<ComplianceService>;

  const baseDoc: ComplianceDocument = {
    id: 42,
    type: 'URSSAF_VIGILANCE',
    label: 'URSSAF Q2',
    fileName: 'urssaf.pdf',
    contentType: 'application/pdf',
    sizeBytes: 1024,
    issuedOn: '2026-01-01',
    expiresOn: '2026-07-01',
    validity: 'VALID',
    createdAt: '2026-01-02T10:00:00Z'
  };

  function create(doc: ComplianceDocument, content$: ReturnType<ComplianceService['content']>) {
    compliance = jasmine.createSpyObj('ComplianceService', ['content']);
    compliance.content.and.returnValue(content$);

    TestBed.configureTestingModule({
      imports: [CompliancePreviewDialogComponent, TranslateModule.forRoot()],
      providers: [
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: ComplianceService, useValue: compliance },
        { provide: MAT_DIALOG_DATA, useValue: doc }
      ]
    });

    const fixture = TestBed.createComponent(CompliancePreviewDialogComponent);
    fixture.detectChanges();
    return fixture;
  }

  it('loads and previews a PDF document, allows downloading, and revokes URL on destroy', () => {
    const createUrlSpy = spyOn(URL, 'createObjectURL').and.returnValue('blob:pdf-preview');
    const revokeUrlSpy = spyOn(URL, 'revokeObjectURL');
    const blob = new Blob(['%PDF-1.4'], { type: 'application/pdf' });

    const fixture = create(baseDoc, of(blob));
    const comp = fixture.componentInstance;

    expect(comp.isPdf).toBeTrue();
    expect(comp.loading).toBeFalse();
    expect(comp.failed).toBeFalse();
    expect(comp.safeResourceUrl).not.toBeNull();
    expect(comp.safeImageUrl).toBeNull();
    expect(comp.safeOpenUrl).not.toBeNull();
    expect(createUrlSpy).toHaveBeenCalledWith(blob);
    expect(fixture.nativeElement.querySelector('iframe.pdf-frame')).not.toBeNull();

    // Trigger download with anchor click stubbed so no real browser download fires
    const anchor = document.createElement('a');
    const clickSpy = spyOn(anchor, 'click');
    const createElementSpy = spyOn(document, 'createElement').and.callFake(((tag: string) =>
      tag === 'a' ? anchor : Document.prototype.createElement.call(document, tag)) as typeof document.createElement);
    comp.download();
    expect(createElementSpy).toHaveBeenCalledWith('a');
    expect(clickSpy).toHaveBeenCalled();

    fixture.destroy();
    expect(revokeUrlSpy).toHaveBeenCalledWith('blob:pdf-preview');
  });

  it('loads and previews an image document', () => {
    spyOn(URL, 'createObjectURL').and.returnValue('blob:img-preview');
    const revokeUrlSpy = spyOn(URL, 'revokeObjectURL');
    const imageDoc: ComplianceDocument = {
      ...baseDoc,
      id: 43,
      fileName: 'kbis.png',
      contentType: 'image/png'
    };

    const fixture = create(imageDoc, of(new Blob(['png'], { type: 'image/png' })));
    const comp = fixture.componentInstance;

    expect(comp.isPdf).toBeFalse();
    expect(comp.safeResourceUrl).toBeNull();
    expect(comp.safeImageUrl).not.toBeNull();
    expect(fixture.nativeElement.querySelector('img.image-preview')).not.toBeNull();

    fixture.destroy();
    expect(revokeUrlSpy).toHaveBeenCalledWith('blob:img-preview');
  });

  it('renders error alert when content fetch fails and skips revoke/download safely', () => {
    const revokeUrlSpy = spyOn(URL, 'revokeObjectURL');
    const fixture = create(baseDoc, throwError(() => new Error('network')));
    const comp = fixture.componentInstance;

    expect(comp.loading).toBeFalse();
    expect(comp.failed).toBeTrue();
    expect(comp.blob).toBeNull();
    expect(fixture.nativeElement.querySelector('[role="alert"]')).not.toBeNull();

    // Safe no-op when blob is null
    comp.download();
    fixture.destroy();
    expect(revokeUrlSpy).not.toHaveBeenCalled();
  });
});
