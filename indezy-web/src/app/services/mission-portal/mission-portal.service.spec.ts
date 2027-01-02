import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../../../environments/environment';
import { MissionPortalService } from './mission-portal.service';
import {
  CreateMissionPortalRequest,
  CreatedMissionPortalLink,
  MissionPortalLink,
  PatchMissionPortalRequest,
  PublicMissionPortal
} from '../../models';

describe('MissionPortalService', () => {
  let service: MissionPortalService;
  let http: HttpTestingController;
  const api = environment.apiUrl;

  const sampleLink: MissionPortalLink = {
    id: 11,
    projectId: 7,
    label: 'Client portal',
    recipientEmail: 'client@example.com',
    expiresAt: null,
    revokedAt: null,
    active: true,
    showCras: true,
    showInvoices: true,
    showCompliancePack: true,
    showPurchaseOrders: false,
    allowTestimonial: true,
    openCount: 3,
    lastOpenedAt: '2026-04-10T10:00:00Z',
    createdAt: '2026-04-01T08:00:00Z',
    version: 1
  };

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), MissionPortalService]
    });
    service = TestBed.inject(MissionPortalService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lists, creates, patches, rotates, and revokes project portal links', () => {
    let links: MissionPortalLink[] = [];
    service.list(7).subscribe(res => (links = res));
    const listReq = http.expectOne(`${api}/projects/7/portal-links`);
    expect(listReq.request.method).toBe('GET');
    listReq.flush([sampleLink]);
    expect(links.length).toBe(1);

    const createPayload: CreateMissionPortalRequest = {
      label: 'Client portal',
      recipientEmail: 'client@example.com',
      showCras: true,
      showInvoices: false,
      sendEmail: true
    };
    let created: CreatedMissionPortalLink | undefined;
    service.create(7, createPayload).subscribe(res => (created = res));
    const createReq = http.expectOne(`${api}/projects/7/portal-links`);
    expect(createReq.request.method).toBe('POST');
    expect(createReq.request.body).toEqual(createPayload);
    createReq.flush({ link: sampleLink, token: 'tok-123' });
    expect(created?.token).toBe('tok-123');

    const patchPayload: PatchMissionPortalRequest = { showInvoices: false };
    let patched: MissionPortalLink | undefined;
    service.patch(7, 11, patchPayload).subscribe(res => (patched = res));
    const patchReq = http.expectOne(`${api}/projects/7/portal-links/11`);
    expect(patchReq.request.method).toBe('PATCH');
    expect(patchReq.request.body).toEqual(patchPayload);
    patchReq.flush({ ...sampleLink, showInvoices: false });
    expect(patched?.showInvoices).toBeFalse();

    let rotated: CreatedMissionPortalLink | undefined;
    service.rotate(7, 11).subscribe(res => (rotated = res));
    const rotateReq = http.expectOne(`${api}/projects/7/portal-links/11/rotate`);
    expect(rotateReq.request.method).toBe('POST');
    expect(rotateReq.request.body).toBeNull();
    rotateReq.flush({ link: sampleLink, token: 'tok-456' });
    expect(rotated?.token).toBe('tok-456');

    service.rotate(7, 11, 2).subscribe();
    const rotateVer = http.expectOne(req => req.url === `${api}/projects/7/portal-links/11/rotate` && req.params.get('version') === '2');
    rotateVer.flush({ link: sampleLink, token: 'tok-789' });

    let revoked = false;
    service.revoke(7, 11).subscribe(() => (revoked = true));
    const revokeReq = http.expectOne(`${api}/projects/7/portal-links/11`);
    expect(revokeReq.request.method).toBe('DELETE');
    revokeReq.flush(null);
    expect(revoked).toBeTrue();

    service.revoke(7, 11, 3).subscribe();
    const revokeVer = http.expectOne(req => req.url === `${api}/projects/7/portal-links/11` && req.params.get('version') === '3');
    revokeVer.flush(null);
  });

  it('opens public portal, downloads PDFs/compliance docs, and decides on CRAs with/without comment', () => {
    const rawToken = 'tok/a+b';
    const encoded = encodeURIComponent(rawToken);

    let portal: PublicMissionPortal | undefined;
    service.openPublic(rawToken).subscribe(res => (portal = res));
    const openReq = http.expectOne(`${api}/public/mission-portal/${encoded}`);
    expect(openReq.request.method).toBe('GET');
    openReq.flush({
      label: 'Client portal',
      seller: { name: 'Studio' },
      missionRole: 'Lead Dev',
      showCras: true,
      showInvoices: true,
      showCompliancePack: true,
      showPurchaseOrders: false,
      allowTestimonial: false,
      cras: [],
      invoices: [],
      purchaseOrders: [],
      complianceDocuments: []
    });
    expect(portal?.missionRole).toBe('Lead Dev');

    let craBlob: Blob | undefined;
    service.downloadPublicCraPdf(rawToken, 4).subscribe(res => (craBlob = res));
    const craReq = http.expectOne(`${api}/public/mission-portal/${encoded}/cras/4/pdf`);
    expect(craReq.request.method).toBe('GET');
    expect(craReq.request.responseType).toBe('blob');
    craReq.flush(new Blob(['pdf'], { type: 'application/pdf' }));
    expect(craBlob?.size).toBe(3);

    service.decidePublicCra(rawToken, 4, true, 'Alice', 'Looks good').subscribe();
    const decideWithComment = http.expectOne(`${api}/public/mission-portal/${encoded}/cras/4/decision`);
    expect(decideWithComment.request.method).toBe('POST');
    expect(decideWithComment.request.body).toEqual({
      approved: true,
      validatorName: 'Alice',
      comment: 'Looks good'
    });
    decideWithComment.flush({ id: 4, year: 2026, month: 4, status: 'APPROVED', workedDays: 20 });

    service.decidePublicCra(rawToken, 5, false, 'Bob').subscribe();
    const decideNoComment = http.expectOne(`${api}/public/mission-portal/${encoded}/cras/5/decision`);
    expect(decideNoComment.request.body).toEqual({
      approved: false,
      validatorName: 'Bob',
      comment: null
    });
    decideNoComment.flush({ id: 5, year: 2026, month: 4, status: 'REJECTED', workedDays: 18 });

    let invBlob: Blob | undefined;
    service.downloadPublicInvoicePdf(rawToken, 9).subscribe(res => (invBlob = res));
    const invReq = http.expectOne(`${api}/public/mission-portal/${encoded}/invoices/9/pdf`);
    expect(invReq.request.responseType).toBe('blob');
    invReq.flush(new Blob(['inv']));
    expect(invBlob?.size).toBe(3);

    let docBlob: Blob | undefined;
    service.downloadPublicComplianceDoc(rawToken, 12).subscribe(res => (docBlob = res));
    const docReq = http.expectOne(`${api}/public/mission-portal/${encoded}/compliance/12`);
    expect(docReq.request.responseType).toBe('blob');
    docReq.flush(new Blob(['doc']));
    expect(docBlob?.size).toBe(3);
  });
});
