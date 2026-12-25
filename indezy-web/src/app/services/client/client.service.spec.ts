import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { AuthService } from '../auth/auth.service';
import { ClientService } from './client.service';

describe('ClientService', () => {
  let service: ClientService;
  let http: HttpTestingController;
  let auth: jasmine.SpyObj<AuthService>;

  beforeEach(() => {
    auth = jasmine.createSpyObj<AuthService>('AuthService', ['getUser']);
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), { provide: AuthService, useValue: auth }]
    });
    service = TestBed.inject(ClientService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lists clients for the signed-in freelance or returns empty when signed out', () => {
    auth.getUser.and.returnValue(null);
    let result: unknown[] | undefined;
    service.getForCurrentFreelance().subscribe(list => result = list);
    expect(result).toEqual([]);

    auth.getUser.and.returnValue({ id: 7 } as never);
    service.getForCurrentFreelance().subscribe();
    http.expectOne(call => call.url.endsWith('/clients/by-freelance/7') && call.method === 'GET').flush([]);
  });

  it('covers CRUD, health (cached and refresh), scorecard, and bulk delete', () => {
    service.getById(3).subscribe();
    http.expectOne(call => call.url.endsWith('/clients/3') && call.method === 'GET').flush({});

    service.getHealth(3).subscribe();
    const h1 = http.expectOne(call => call.url.endsWith('/clients/3/health') && call.method === 'GET');
    expect(h1.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    h1.flush({});

    service.getHealth(3, true).subscribe();
    const h2 = http.expectOne(call => call.url.endsWith('/clients/3/health?refresh=true') && call.method === 'GET');
    expect(h2.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    h2.flush({});

    service.getScorecard(3).subscribe();
    const sc = http.expectOne(call => call.url.endsWith('/clients/3/scorecard') && call.method === 'GET');
    expect(sc.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();
    sc.flush({});

    service.create({ companyName: 'Acme' } as never).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/clients') && call.method === 'POST').request.body).toEqual({ companyName: 'Acme' });

    service.update(3, { companyName: 'Acme SA' } as never).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/clients/3') && call.method === 'PUT').request.body).toEqual({ companyName: 'Acme SA' });

    service.delete(3).subscribe();
    http.expectOne(call => call.url.endsWith('/clients/3') && call.method === 'DELETE');

    service.deleteAll([3, 4]).subscribe();
    expect(http.expectOne(call => call.url.endsWith('/clients/bulk-delete') && call.method === 'POST').request.body).toEqual({ ids: [3, 4] });
  });
});
