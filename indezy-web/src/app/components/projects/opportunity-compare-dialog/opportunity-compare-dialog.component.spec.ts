import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { ProjectDto, ProjectStatus } from '../../../models';
import { CommuteInfoDto } from '../../../models/commute.models';
import { ProjectService } from '../../../services/project/project.service';
import { CommuteService } from '../../../services/commute/commute.service';
import { ClientService } from '../../../services/client/client.service';
import { CompanyReputationService } from '../../../services/company-reputation/company-reputation.service';
import { ExternalBenchmarksService } from '../../../services/external-benchmarks/external-benchmarks.service';
import { OpportunityCompareDialogComponent } from './opportunity-compare-dialog.component';

describe('OpportunityCompareDialogComponent', () => {
  function setup(projectIds: number[] = [1, 2]): ComponentFixture<OpportunityCompareDialogComponent> {
    TestBed.resetTestingModule();
    const p1: ProjectDto = {
      id: 1, role: 'Lead Java', status: ProjectStatus.INTERVIEW, dailyRate: 650, workMode: 'HYBRID',
      clientId: 10, clientName: 'Banque Alpha', middlemanName: 'ESN One'
    } as ProjectDto;
    const p2: ProjectDto = {
      id: 2, role: 'Staff Architect', status: ProjectStatus.OFFER, dailyRate: 700, workMode: 'REMOTE',
      clientId: 20, clientName: 'Tech Beta'
    } as ProjectDto;

    const projects = jasmine.createSpyObj<ProjectService>('ProjectService', ['getById']);
    projects.getById.and.callFake((id: number) => id === 1 ? of(p1) : id === 2 ? of(p2) : throwError(() => new Error('missing')));

    const commute = jasmine.createSpyObj<CommuteService>('CommuteService', ['getProjectCommute']);
    commute.getProjectCommute.and.callFake((id: number) => of(id === 1
      ? [{ travelMode: 'TRANSIT', durationInSeconds: 2700, monthlySeconds: 72000, remote: false } as CommuteInfoDto]
      : [{ travelMode: 'TRANSIT', durationInSeconds: 0, monthlySeconds: 0, remote: true } as CommuteInfoDto]));

    const clients = jasmine.createSpyObj<ClientService>('ClientService', ['getHealth']);
    clients.getHealth.and.callFake((id: number) => id === 10
      ? of({ closed: false, procedure: null, procedureOn: null, checked: true })
      : of({ closed: false, procedure: 'REDRESSEMENT', procedureOn: '2026-01-10', checked: true }));

    const reputation = jasmine.createSpyObj<CompanyReputationService>('CompanyReputationService', ['lookupCached']);
    reputation.lookupCached.and.callFake((name?: string | null) => name === 'ESN One'
      ? of({
        companyKey: 'name:esn one', companyName: 'ESN One', siren: null, kind: 'ESN',
        reviewCount: 4, missionCount: 4, interviewCount: 0, missionOverall: 4.4, paymentAverage: 4.5,
        rateAverage: 4.2, interviewOverall: null, wouldWorkAgainPercent: 80, verifiedBillingCount: 2,
        paymentDays: 32, marginLow: 15, marginHigh: 20, offerRate: 45, negativeSignalCount: 0,
        topRedFlags: [], inMyCrm: true, myClientId: 99
      })
      : of(null));

    const benchmarks = jasmine.createSpyObj<ExternalBenchmarksService>('ExternalBenchmarksService', ['get']);
    benchmarks.get.and.returnValue(of({
      clientId: 10, companyName: 'Banque Alpha', siren: null, openData: null, links: [],
      snapshot: {
        id: 1, source: 'GLASSDOOR', overallRating: 3.9, cultureRating: null, workLifeRating: null,
        managementRating: null, compensationRating: null, recommendPercent: 72, ceoApprovalPercent: null,
        reviewCount: 420, sourceUrl: null, capturedAt: '2026-12-01T10:00:00', notes: null
      },
      realityGap: null
    }));

    const ref = jasmine.createSpyObj<MatDialogRef<OpportunityCompareDialogComponent>>('MatDialogRef', ['close']);

    TestBed.configureTestingModule({
      imports: [OpportunityCompareDialogComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: MAT_DIALOG_DATA, useValue: { projectIds } },
        { provide: MatDialogRef, useValue: ref },
        { provide: ProjectService, useValue: projects },
        { provide: CommuteService, useValue: commute },
        { provide: ClientService, useValue: clients },
        { provide: CompanyReputationService, useValue: reputation },
        { provide: ExternalBenchmarksService, useValue: benchmarks }
      ]
    });
    const fixture = TestBed.createComponent(OpportunityCompareDialogComponent);
    fixture.detectChanges();
    return fixture;
  }

  it('compares shortlisted opportunities with effective net TJM, reputation, margin, health, and Glassdoor', () => {
    const fixture = setup([1, 2]);
    const el = fixture.nativeElement as HTMLElement;
    expect(el.textContent).toContain('Lead Java');
    expect(el.textContent).toContain('Staff Architect');
    expect(el.textContent).toContain('15–20%');
    expect(el.textContent).toContain('3.9/5');
    expect(fixture.componentInstance.bestEffectiveRate).toBe(700);
    expect(fixture.componentInstance.items[0].effectiveDailyRate).toBeLessThan(650);
    fixture.componentInstance.close();
  });

  it('handles empty selection gracefully', () => {
    const fixture = setup([]);
    expect(fixture.componentInstance.loading).toBeFalse();
    expect(fixture.componentInstance.items.length).toBe(0);
  });
});
