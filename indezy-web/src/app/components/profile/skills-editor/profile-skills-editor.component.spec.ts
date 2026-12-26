import { CdkDragDrop } from '@angular/cdk/drag-drop';
import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { FormBuilder, FormGroup } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { AuthService } from '../../../services/auth/auth.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ProjectService } from '../../../services/project/project.service';
import { SkillNamesService } from '../../../services/skill/skill-names.service';
import { SkillNames } from '../../../shared/utils/skill-names';
import { ProfileSkillsEditorComponent, SUGGESTED_SKILLS } from './profile-skills-editor.component';

describe('ProfileSkillsEditorComponent', () => {
  let fixture: ComponentFixture<ProfileSkillsEditorComponent>;
  let component: ProfileSkillsEditorComponent;
  let form: FormGroup;

  function create(skills: string[] | null = [], skillDetails: Record<string, unknown> | null = {}): void {
    TestBed.configureTestingModule({
      imports: [ProfileSkillsEditorComponent, TranslateModule.forRoot()],
      providers: [{ provide: SkillNamesService, useValue: { names$: of(new SkillNames({ JavaScript: ['JS', 'ECMAScript'], Kubernetes: ['K8s'] })) } }]
    });
    form = new FormBuilder().group({ skills: [skills], skillDetails: [skillDetails] });
    fixture = TestBed.createComponent(ProfileSkillsEditorComponent);
    component = fixture.componentInstance;
    component.form = form;
    fixture.detectChanges();
  }

  function element(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  it('adds a written skill, trimmed and cut to 60 characters, once whatever its case', () => {
    create(['Angular']);

    component.newSkill.setValue('  Rust  ');
    component.add();
    component.add('rust');
    component.add('ANGULAR');
    component.add('   ');
    component.add('x'.repeat(80));

    expect(form.value.skills).toEqual(['Angular', 'Rust', 'x'.repeat(60)]);
    expect(component.newSkill.value).toBe('');
    expect(form.dirty).toBe(true);
  });

  it('adds the skill typed when Enter is pressed', () => {
    create();
    const input = element().querySelector<HTMLInputElement>('.skill-input input')!;
    input.value = 'Elixir';
    input.dispatchEvent(new Event('input'));

    input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter' }));

    expect(form.value.skills).toEqual(['Elixir']);
  });

  it('stops at 50 skills and says so', () => {
    create(Array.from({ length: 50 }, (_, i) => `Skill ${i}`));

    component.add('One more');

    expect(form.value.skills.length).toBe(50);
    expect(component.full).toBe(true);
    expect(element().textContent).toContain('profile.skillsLimit');
  });

  it('suggests the known skills containing what is typed, without those already named', () => {
    create(['java']);

    component.newSkill.setValue('JA');

    expect(component.suggestions).toEqual(SUGGESTED_SKILLS.filter(s => s.toLowerCase().includes('ja') && s !== 'Java'));
    expect(component.suggestions).toContain('JavaScript');
  });

  it('keeps a level and years per skill, and drops a detail left empty', () => {
    create(['Java', 'Go']);

    component.setLevel('Java', 'EXPERT');
    component.setYears('Java', '12');
    component.setYears('Go', '3');
    expect(form.value.skillDetails).toEqual({ Java: { level: 'EXPERT', years: 12 }, Go: { years: 3 } });

    component.setYears('Java', '');
    component.setLevel('Go', null);
    component.setYears('Go', '2.5');
    expect(form.value.skillDetails).toEqual({ Java: { level: 'EXPERT' } });

    component.setYears('Java', '61');
    component.setYears('Java', '-1');
    component.setLevel('Java', null);
    expect(form.value.skillDetails).toEqual({});
  });

  it('removes a skill with its detail', () => {
    create(['Java', 'Go'], { Java: { level: 'ADVANCED', years: 4 }, Go: { years: 1 } });

    element().querySelector<HTMLButtonElement>('.skill-row button.remove-skill')!.click();

    expect(form.value.skills).toEqual(['Go']);
    expect(form.value.skillDetails).toEqual({ Go: { years: 1 } });
  });

  it('shows each skill with its years and an empty state otherwise', () => {
    create(['Java'], { Java: { years: 7 } });

    expect(element().querySelector('.skill-name')!.textContent!.trim()).toBe('Java');
    expect(element().querySelector<HTMLInputElement>('.skill-years input')!.value).toBe('7');
    expect(component.detail('Go')).toEqual({});

    form.patchValue({ skills: [] });
    fixture.detectChanges();
    expect(element().textContent).toContain('profile.noSkills');
  });

  it('treats missing skills and details as empty', () => {
    create(null, null);

    expect(component.skills).toEqual([]);
    component.setLevel('Java', 'BEGINNER');
    expect(form.value.skillDetails).toEqual({ Java: { level: 'BEGINNER' } });
    component.add('Java');
    expect(form.value.skills).toEqual(['Java']);
  });

  it('sets the years typed in a row', () => {
    create(['Java']);
    const input = element().querySelector<HTMLInputElement>('.skill-years input')!;
    input.value = '5';

    input.dispatchEvent(new Event('change'));

    expect(form.value.skillDetails).toEqual({ Java: { years: 5 } });
  });

  it('takes another spelling of a listed skill as the same skill and says under which name', () => {
    create(['JavaScript', 'Spring Boot']);

    component.add('js');
    expect(component.alreadyListed).toBe('JavaScript');
    component.add('spring-boot');
    expect(component.alreadyListed).toBe('Spring Boot');
    fixture.detectChanges();
    expect(element().textContent).toContain('profile.skillAlreadyListed');

    const input = element().querySelector<HTMLInputElement>('.skill-input input')!;
    input.value = 'E';
    input.dispatchEvent(new Event('input'));
    expect(component.alreadyListed).toBeNull();
    component.add('Elixir');
    expect(component.alreadyListed).toBeNull();
    expect(form.value.skills).toEqual(['JavaScript', 'Spring Boot', 'Elixir']);
  });

  it('suggests a skill from one of its aliases', () => {
    create();

    component.newSkill.setValue('k8');

    expect(component.suggestions).toEqual(['Kubernetes']);
  });

  it('offers to merge spellings of one skill, keeping the most their details say, where the first was', () => {
    create(['Go', 'JS', 'Java', 'javascript', 'K8s'], {
      JS: { level: 'INTERMEDIATE', years: 6 }, javascript: { level: 'EXPERT', years: 2 }, Go: { years: 1 }
    });

    expect(component.merges).toEqual([
      { canonical: 'JavaScript', skills: ['JS', 'javascript'] },
      { canonical: 'Kubernetes', skills: ['K8s'] }
    ]);
    fixture.detectChanges();
    const merges = element().querySelectorAll('.skill-merge');
    expect(merges.length).toBe(2);
    merges[0].querySelector('button')!.click();

    expect(form.value.skills).toEqual(['Go', 'JavaScript', 'Java', 'K8s']);
    expect(form.value.skillDetails).toEqual({ Go: { years: 1 }, JavaScript: { level: 'EXPERT', years: 6 } });

    component.merge(component.merges[0]);
    expect(form.value.skills).toEqual(['Go', 'JavaScript', 'Java', 'Kubernetes']);
    expect(form.value.skillDetails).toEqual({ Go: { years: 1 }, JavaScript: { level: 'EXPERT', years: 6 } });
    expect(component.merges).toEqual([]);
  });

  it('reorders skills, renames inline migrating details, and merges all duplicate groups at once', () => {
    create(['JS', 'K8s', 'Go'], { JS: { level: 'ADVANCED', years: 5 }, Go: { years: 2 } });

    component.moveSkill(2, -1);
    expect(form.value.skills).toEqual(['JS', 'Go', 'K8s']);

    component.startEdit('Go');
    component.editValue = 'Golang';
    component.commitEdit();
    expect(form.value.skills).toEqual(['JS', 'Golang', 'K8s']);
    expect(form.value.skillDetails.Golang).toEqual({ years: 2 });
    expect(form.value.skillDetails.Go).toBeUndefined();

    component.mergeAll();
    expect(form.value.skills).toEqual(['JavaScript', 'Golang', 'Kubernetes']);
    expect(form.value.skillDetails.JavaScript).toEqual({ level: 'ADVANCED', years: 5 });
    expect(component.merges).toEqual([]);
  });

  it('handles drag-and-drop, bounds guards, inline edit guards/merges and removing the edited skill', () => {
    create(['Java', 'JS', 'JavaScript'], { JS: { level: 'EXPERT', years: 7 }, JavaScript: { years: 3 } });

    // Same-index drop & out-of-bounds moveSkill are no-ops
    form.markAsPristine();
    component.drop({ previousIndex: 0, currentIndex: 0 } as CdkDragDrop<string[]>);
    component.moveSkill(0, -1);
    component.moveSkill(2, 1);
    expect(form.dirty).toBeFalse();

    // Valid drop reorders and marks dirty
    component.drop({ previousIndex: 0, currentIndex: 2 } as CdkDragDrop<string[]>);
    expect(form.value.skills).toEqual(['JS', 'JavaScript', 'Java']);
    expect(form.dirty).toBeTrue();

    // commitEdit guards: not editing, blank, unchanged, comma
    component.commitEdit();
    component.startEdit('Java');
    component.editValue = '   ';
    component.commitEdit();
    component.startEdit('Java');
    component.editValue = 'Java';
    component.commitEdit();
    component.startEdit('Java');
    component.editValue = 'Java, Kotlin';
    component.commitEdit();
    expect(form.value.skills).toEqual(['JS', 'JavaScript', 'Java']);

    // Inline rename onto an existing skill merges missing detail fields without overwriting existing ones
    component.startEdit('JS');
    component.editValue = 'JavaScript';
    component.commitEdit();
    expect(form.value.skills).toEqual(['JavaScript', 'Java']);
    expect(form.value.skillDetails.JavaScript).toEqual({ level: 'EXPERT', years: 3 });

    // Inline rename fills target years when target has no years yet
    form.patchValue({ skills: ['Go', 'Golang'], skillDetails: { Go: { years: 4 }, Golang: { level: 'ADVANCED' } } });
    component.startEdit('Go');
    component.editValue = 'Golang';
    component.commitEdit();
    expect(form.value.skillDetails.Golang).toEqual({ level: 'ADVANCED', years: 4 });
    form.patchValue({ skills: ['JavaScript', 'Java'], skillDetails: { JavaScript: { level: 'EXPERT', years: 3 } } });

    // Removing the skill currently being edited cancels edit state
    component.startEdit('Java');
    component.remove('Java');
    expect(component.editingSkill).toBeNull();
    expect(component.editValue).toBe('');
  });

  it('renames a skill across the workspace via dialog and handles cancel and errors', () => {
    const dialog = jasmine.createSpyObj<MatDialog>('MatDialog', ['open']);
    const projectService = jasmine.createSpyObj<ProjectService>('ProjectService', ['renameTag']);
    const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error']);
    let userId: number | null = null;
    TestBed.configureTestingModule({
      imports: [ProfileSkillsEditorComponent, TranslateModule.forRoot()],
      providers: [
        { provide: SkillNamesService, useValue: { names$: of(new SkillNames({})) } },
        { provide: MatDialog, useValue: dialog },
        { provide: ProjectService, useValue: projectService },
        { provide: AuthService, useValue: { getUser: () => (userId ? { id: userId } : null) } },
        { provide: NotificationService, useValue: notifications }
      ]
    });
    form = new FormBuilder().group({ skills: [['Java', 'Go']], skillDetails: [{ Java: { years: 8 } }] });
    fixture = TestBed.createComponent(ProfileSkillsEditorComponent);
    component = fixture.componentInstance;
    component.form = form;
    fixture.detectChanges();

    // No user -> cannot rename across workspace
    expect(component.canRenameAcrossWorkspace).toBeFalse();
    component.openWorkspaceRename();
    expect(dialog.open).not.toHaveBeenCalled();

    userId = 42;
    expect(component.canRenameAcrossWorkspace).toBeTrue();

    // Dialog cancelled -> no API call
    dialog.open.and.returnValue({ afterClosed: () => of(undefined) } as never);
    component.openWorkspaceRename();
    expect(projectService.renameTag).not.toHaveBeenCalled();

    // Dialog confirmed -> updates local skill without marking form dirty & notifies
    form.markAsPristine();
    dialog.open.and.returnValue({ afterClosed: () => of({ from: 'Java', to: 'Java 25' }) } as never);
    projectService.renameTag.and.returnValue(of(3));
    component.openWorkspaceRename();
    expect(projectService.renameTag).toHaveBeenCalledWith(42, 'Java', 'Java 25');
    expect(form.value.skills).toEqual(['Java 25', 'Go']);
    expect(form.value.skillDetails['Java 25']).toEqual({ years: 8 });
    expect(form.dirty).toBeFalse();
    expect(notifications.success).toHaveBeenCalledWith('projects.skills.renameSuccess', 3000, { count: 3 });

    // Error handling: 400 refused and 500 generic error
    dialog.open.and.returnValue({ afterClosed: () => of({ from: 'Go', to: 'Rust' }) } as never);
    projectService.renameTag.and.returnValue(throwError(() => new HttpErrorResponse({ status: 400 })));
    component.openWorkspaceRename();
    expect(notifications.error).toHaveBeenCalledWith('projects.skills.renameRefused');

    projectService.renameTag.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.openWorkspaceRename();
    expect(notifications.error).toHaveBeenCalledWith('projects.skills.renameError');
  });
});
