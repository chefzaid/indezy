import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';
import { Subject, of, throwError } from 'rxjs';
import { Education, Experience } from '../../../models';
import { CareerService } from '../../../services/career/career.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { ProfileCareerComponent } from './profile-career.component';

describe('ProfileCareerComponent', () => {
  let career: jasmine.SpyObj<CareerService>;
  let dialog: jasmine.SpyObj<MatDialog>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  const bank: Experience = { id: 1, employer: 'Banque', title: 'Dev Java', startsOn: '2015-09-01', endsOn: null, stack: 'Java',
    shownPublicly: true };
  const insa: Education = { id: 2, school: 'INSA Lyon', degree: 'Ingénieure', startYear: 2010, endYear: 2015, shownPublicly: false };

  function create(): { component: ProfileCareerComponent; element: HTMLElement } {
    career = jasmine.createSpyObj('CareerService', ['experiences', 'educations', 'createExperience', 'updateExperience', 'deleteExperience',
      'createEducation', 'updateEducation', 'deleteEducation']);
    Object.assign(career, { changed: new Subject<void>() });
    career.experiences.and.returnValue(of([bank]));
    career.educations.and.returnValue(of([insa]));
    dialog = jasmine.createSpyObj('MatDialog', ['open']);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    notifications = jasmine.createSpyObj('NotificationService', ['error', 'errorWithAction']);
    notifications.errorWithAction.and.returnValue(of(undefined));
    TestBed.configureTestingModule({
      imports: [ProfileCareerComponent, TranslateModule.forRoot()],
      providers: [{ provide: CareerService, useValue: career }, { provide: MatDialog, useValue: dialog },
        { provide: ConfirmDialogService, useValue: confirm }, { provide: NotificationService, useValue: notifications }]
    });
    const fixture = TestBed.createComponent(ProfileCareerComponent);
    fixture.detectChanges();
    return { component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement };
  }

  function closing(value: unknown): void {
    dialog.open.and.returnValue({ afterClosed: () => of(value) } as ReturnType<MatDialog['open']>);
  }

  it('lists the past positions and schools', () => {
    const { component, element } = create();
    expect(element.querySelector('[data-experience="1"]')?.textContent).toContain('Dev Java · Banque');
    expect(element.querySelector('[data-education="2"]')?.textContent).toContain('Ingénieure · INSA Lyon');
    expect(component.years(insa)).toBe('2010 – 2015');
    expect(component.years({ ...insa, startYear: null })).toBe('2015');
  });

  it('adds, changes and deletes a position, reading the lists again', () => {
    const { component } = create();
    const details = { employer: 'Autre', title: 'Lead', shownPublicly: false };
    closing(details);
    career.createExperience.and.returnValue(of({ ...details, id: 5 }));
    component.addExperience();
    expect(career.createExperience).toHaveBeenCalledWith(details);
    expect(career.experiences).toHaveBeenCalledTimes(2);

    career.updateExperience.and.returnValue(of(bank));
    component.editExperience(bank);
    expect(career.updateExperience).toHaveBeenCalledWith(1, details);

    confirm.confirm.and.returnValue(of(true));
    career.deleteExperience.and.returnValue(of(undefined));
    component.removeExperience(bank);
    expect(component.experiences).toEqual([]);

    // A closed dialog saves nothing.
    closing(undefined);
    component.addExperience();
    expect(career.createExperience).toHaveBeenCalledTimes(1);
  });

  it('adds, changes and deletes a school, saying when it fails', () => {
    const { component } = create();
    const details = { school: 'Lycée', shownPublicly: true };
    closing(details);
    career.createEducation.and.returnValue(throwError(() => new Error('down')));
    component.addEducation();
    expect(notifications.error).toHaveBeenCalledWith('career.saveError');

    career.updateEducation.and.returnValue(of(insa));
    component.editEducation(insa);
    expect(career.updateEducation).toHaveBeenCalledWith(2, details);

    confirm.confirm.and.returnValue(of(true));
    career.deleteEducation.and.returnValue(throwError(() => new Error('down')));
    component.removeEducation(insa);
    expect(notifications.error).toHaveBeenCalledWith('career.deleteError');
    career.deleteEducation.and.returnValue(of(undefined));
    component.removeEducation(insa);
    expect(component.educations).toEqual([]);

    career.experiences.and.returnValue(throwError(() => new Error('down')));
    career.changed.next();
    expect(notifications.error).toHaveBeenCalledWith('career.loadError');
  });

  it('says when a position cannot be saved or deleted, adds a school, and says when the schools or a change cannot be read', () => {
    const { component } = create();
    closing({ employer: 'Autre', title: 'Lead', shownPublicly: false });
    career.createExperience.and.returnValue(throwError(() => new Error('down')));
    component.addExperience();
    career.updateExperience.and.returnValue(throwError(() => new Error('down')));
    component.editExperience(bank);
    expect(notifications.error.calls.allArgs()).toEqual([['career.saveError'], ['career.saveError']]);
    // A profile holding as many positions or schools as it keeps says so.
    career.createExperience.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.addExperience();
    expect(notifications.error).toHaveBeenCalledWith('career.limit');
    notifications.error.calls.reset();
    confirm.confirm.and.returnValue(of(true));
    career.deleteExperience.and.returnValue(throwError(() => new Error('down')));
    component.removeExperience(bank);
    expect(notifications.error).toHaveBeenCalledWith('career.deleteError');
    expect(component.experiences).toEqual([bank]);

    const lycee = { school: 'Lycée', shownPublicly: true };
    closing(lycee);
    career.createEducation.and.returnValue(of({ ...lycee, id: 6 }));
    career.educations.and.returnValue(of([insa, { ...lycee, id: 6 }]));
    component.addEducation();
    expect(component.educations.map(education => education.id)).toEqual([2, 6]);
    career.updateEducation.and.returnValue(throwError(() => new Error('down')));
    notifications.error.calls.reset();
    component.editEducation(insa);
    expect(notifications.error).toHaveBeenCalledWith('career.saveError');

    career.createEducation.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.addEducation();
    expect(notifications.error).toHaveBeenCalledWith('career.limit');

    career.educations.and.returnValue(throwError(() => new Error('down')));
    notifications.error.calls.reset();
    component.reload();
    expect(notifications.error).toHaveBeenCalledOnceWith('career.loadError');
  });

  it('forwards @Version on edit, recovers from 409 conflicts and guards double deletes', () => {
    const { component } = create();
    const reloadAction$ = new Subject<void>();
    notifications.errorWithAction.and.returnValue(reloadAction$);
    const versionedExp: Experience = { ...bank, version: 3 };
    const versionedEdu: Education = { ...insa, version: 4 };
    const expDetails = { employer: 'Banque', title: 'Staff', shownPublicly: true };
    closing(expDetails);
    career.updateExperience.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.editExperience(versionedExp);
    expect(career.updateExperience).toHaveBeenCalledWith(1, { ...expDetails, version: 3 });
    expect(notifications.errorWithAction).toHaveBeenCalledWith('errors.recordChangedMeanwhile', 'common.reload', 8000);
    career.experiences.calls.reset();
    reloadAction$.next();
    expect(career.experiences).toHaveBeenCalled();

    const eduDetails = { school: 'INSA Lyon', shownPublicly: true };
    closing(eduDetails);
    career.updateEducation.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.editEducation(versionedEdu);
    expect(career.updateEducation).toHaveBeenCalledWith(2, { ...eduDetails, version: 4 });
    career.educations.calls.reset();
    reloadAction$.next();
    expect(career.educations).toHaveBeenCalled();

    // Concurrent delete guard ignores a second delete while the first is pending
    const deleteExp$ = new Subject<void>();
    confirm.confirm.and.returnValue(of(true));
    career.deleteExperience.and.returnValue(deleteExp$);
    component.removeExperience(bank);
    component.removeExperience(bank);
    expect(career.deleteExperience).toHaveBeenCalledTimes(1);
    deleteExp$.next();
    deleteExp$.complete();

    const deleteEdu$ = new Subject<void>();
    career.deleteEducation.and.returnValue(deleteEdu$);
    component.removeEducation(insa);
    component.removeEducation(insa);
    expect(career.deleteEducation).toHaveBeenCalledTimes(1);
    deleteEdu$.next();
    deleteEdu$.complete();
  });
});
