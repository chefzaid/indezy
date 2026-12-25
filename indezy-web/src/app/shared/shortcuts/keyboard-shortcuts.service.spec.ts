import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { MatDialog } from '@angular/material/dialog';
import { GlobalSearchDialogComponent } from '../../components/global-search/global-search-dialog.component';
import { AuthService } from '../../services/auth/auth.service';
import { KeyboardShortcutsService } from './keyboard-shortcuts.service';
import { ShortcutHelpComponent } from './shortcut-help.component';
import { NotificationService } from '../../services/notification/notification.service';
import { TranslateModule } from '@ngx-translate/core';

describe('workspace keyboard shortcuts', () => {
  let service: KeyboardShortcutsService;
  let router: jasmine.SpyObj<Router>;
  let auth: jasmine.SpyObj<AuthService>;
  let dialog: jasmine.SpyObj<MatDialog>;
  let surface: HTMLDivElement;

  beforeEach(() => {
    router = jasmine.createSpyObj('Router', ['navigate']);
    router.navigate.and.resolveTo(true);
    auth = jasmine.createSpyObj('AuthService', ['isAuthenticated']);
    auth.isAuthenticated.and.returnValue(true);
    dialog = jasmine.createSpyObj('MatDialog', ['open']);
    TestBed.configureTestingModule({ imports: [TranslateModule.forRoot()], providers: [
      { provide: Router, useValue: router }, { provide: AuthService, useValue: auth },
      { provide: MatDialog, useValue: dialog },
      { provide: NotificationService, useValue: jasmine.createSpyObj('NotificationService', ['error']) }
    ] });
    service = TestBed.inject(KeyboardShortcutsService);
    surface = document.createElement('div');
    document.body.append(surface);
  });
  afterEach(() => surface.remove());

  function press(code: string, target: Element = surface, options: KeyboardEventInit = {}): KeyboardEvent {
    const event = new KeyboardEvent('keydown', { code, altKey: true, shiftKey: true, cancelable: true, ...options });
    Object.defineProperty(event, 'target', { value: target });
    service.handle(event);
    return event;
  }

  it('creates a project and focuses search only after navigation finishes', async () => {
    expect(press('KeyN').defaultPrevented).toBeTrue();
    expect(router.navigate).toHaveBeenCalledWith(['/projects/new']);
    const focus = jasmine.createSpy('focus');
    const subscription = service.focusProjectSearch$.subscribe(focus);
    press('KeyF');
    expect(focus).not.toHaveBeenCalled();
    await Promise.resolve();
    expect(router.navigate).toHaveBeenCalledWith(['/projects']);
    expect(focus).toHaveBeenCalledTimes(1);
    subscription.unsubscribe();
  });

  it('opens help from its shortcut, the search once loaded, and leaves unrelated keys alone', async () => {
    expect(press('KeyH').defaultPrevented).toBeTrue();
    expect(dialog.open).toHaveBeenCalledWith(ShortcutHelpComponent, { width: '560px', maxWidth: '95vw' });

    expect(press('KeyS').defaultPrevented).toBeTrue();
    await TestBed.inject(KeyboardShortcutsService).openSearch();
    expect(dialog.open).toHaveBeenCalledWith(GlobalSearchDialogComponent, jasmine.objectContaining({ width: '640px', ariaLabel: 'globalSearch.label' }));
    expect(press('KeyX').defaultPrevented).toBeFalse();
  });

  it('keeps a focus request until the destination mounts, then consumes it once', async () => {
    press('KeyF');
    await Promise.resolve();
    const focus = jasmine.createSpy('focus').and.callFake(() => service.acknowledgeSearchFocus());
    const subscription = service.focusProjectSearch$.subscribe(focus);
    expect(focus).toHaveBeenCalledTimes(1);
    subscription.unsubscribe();
    const nextVisit = service.focusProjectSearch$.subscribe(focus);
    expect(focus).toHaveBeenCalledTimes(1);
    nextVisit.unsubscribe();
  });

  it('opens the current project stage menu without choosing a stage', () => {
    const button = document.createElement('button');
    button.setAttribute('data-project-status', '');
    surface.append(button);
    const clicked = jasmine.createSpy('click');
    button.addEventListener('click', clicked);
    press('KeyM');
    expect(document.activeElement).toBe(button);
    expect(clicked).toHaveBeenCalledTimes(1);
    expect(router.navigate).not.toHaveBeenCalled();
    button.disabled = true;
    expect(press('KeyM').defaultPrevented).toBeFalse();
    expect(clicked).toHaveBeenCalledTimes(1);
  });

  it('opens the focused card with its stage menu and ignores unfocused cards', () => {
    surface.setAttribute('data-project-id', '42');
    const child = document.createElement('button');
    surface.append(child);
    press('KeyM', child);
    expect(router.navigate).toHaveBeenCalledWith(['/projects', '42'], { queryParams: { focus: 'status' } });
    router.navigate.calls.reset();
    expect(press('KeyM', document.body).defaultPrevented).toBeFalse();
    surface.setAttribute('data-project-id', 'invalid');
    expect(press('KeyM', child).defaultPrevented).toBeFalse();
    expect(router.navigate).not.toHaveBeenCalled();
  });

  it('supports AZERTY Alt+Shift+M (code Semicolon, key M) and focuses visible page search on Alt+Shift+F', () => {
    surface.setAttribute('data-project-id', '77');
    const child = document.createElement('button');
    surface.append(child);
    press('Semicolon', child, { key: 'M' });
    expect(router.navigate).toHaveBeenCalledWith(['/projects', '77'], { queryParams: { focus: 'status' } });

    router.navigate.calls.reset();
    const search = document.createElement('input');
    search.type = 'search';
    surface.append(search);
    press('KeyF', surface, { key: 'F' });
    expect(document.activeElement).toBe(search);
    expect(router.navigate).not.toHaveBeenCalled();
  });

  it('does not interrupt editable fields or their nested content', () => {
    for (const html of ['<input>', '<textarea></textarea>', '<select></select>',
      '<div contenteditable="true"><span>Typing</span></div>', '<div role="combobox"></div>']) {
      surface.innerHTML = html;
      press('KeyN', surface.querySelector('span') ?? surface.firstElementChild!);
    }
    expect(router.navigate).not.toHaveBeenCalled();
  });

  it('does not interrupt open menus, selection panels or dialogs', () => {
    const overlay = document.createElement('div');
    overlay.className = 'cdk-overlay-container';
    const panel = document.createElement('div');
    overlay.append(panel);
    document.body.append(overlay);
    for (const role of ['dialog', 'menu', 'listbox']) {
      panel.setAttribute('role', role);
      press('KeyN');
    }
    overlay.remove();
    expect(router.navigate).not.toHaveBeenCalled();
  });

  it('still works beside a list of options shown in the page, such as filter chips', () => {
    const chips = document.createElement('div');
    chips.setAttribute('role', 'listbox');
    surface.append(chips);

    expect(press('KeyN').defaultPrevented).toBeTrue();
    expect(router.navigate).toHaveBeenCalledWith(['/projects/new']);
  });

  it('ignores signed-out sessions, repeats, composition and other modifier combinations', () => {
    for (const options of [{ repeat: true }, { isComposing: true }, { altKey: false },
      { shiftKey: false }, { ctrlKey: true }, { metaKey: true }]) {
      expect(press('KeyN', surface, options).defaultPrevented).toBeFalse();
    }
    auth.isAuthenticated.and.returnValue(false);
    press('KeyN');
    expect(router.navigate).not.toHaveBeenCalled();
  });

  it('opens global search on Ctrl/Cmd+K (unless a panel is open), voice capture on Alt+Shift+V, and skips hidden/disabled search inputs', async () => {
    const ctrlK = new KeyboardEvent('keydown', { key: 'k', code: 'KeyK', ctrlKey: true, cancelable: true });
    Object.defineProperty(ctrlK, 'target', { value: document });
    service.handle(ctrlK);
    expect(ctrlK.defaultPrevented).toBeTrue();

    const metaK = new KeyboardEvent('keydown', { key: 'K', code: 'KeyK', metaKey: true, cancelable: true });
    Object.defineProperty(metaK, 'target', { value: surface });
    service.handle(metaK);
    expect(metaK.defaultPrevented).toBeTrue();

    // Blocked when a CDK overlay dialog is open
    const overlay = document.createElement('div');
    overlay.className = 'cdk-overlay-container';
    const panel = document.createElement('div');
    panel.setAttribute('role', 'dialog');
    overlay.append(panel);
    document.body.append(overlay);
    const blockedK = new KeyboardEvent('keydown', { key: 'k', code: 'KeyK', ctrlKey: true, cancelable: true });
    service.handle(blockedK);
    expect(blockedK.defaultPrevented).toBeFalse();
    overlay.remove();

    // Alt+Shift+V opens VoiceCaptureDialog
    expect(press('KeyV').defaultPrevented).toBeTrue();
    await service.openVoiceCapture();
    expect(dialog.open).toHaveBeenCalled();

    // defaultPrevented event and unknown non-letter code/key are ignored
    const already = new KeyboardEvent('keydown', { code: 'KeyN', altKey: true, shiftKey: true, cancelable: true });
    already.preventDefault();
    service.handle(already);
    expect(router.navigate).not.toHaveBeenCalled();
    expect(press('Digit1', surface, { key: '!' }).defaultPrevented).toBeFalse();

    // Disabled search input is skipped so Alt+Shift+F navigates to /projects
    const disabledSearch = document.createElement('input');
    disabledSearch.type = 'search';
    disabledSearch.disabled = true;
    surface.append(disabledSearch);
    press('KeyF');
    await Promise.resolve();
    expect(router.navigate).toHaveBeenCalledWith(['/projects']);

    // Direct events with non-Element target or missing code are handled safely
    const detached = new KeyboardEvent('keydown', { key: 'n', code: 'KeyN', altKey: true, shiftKey: true, cancelable: true });
    service.handle(detached);
    expect(detached.defaultPrevented).toBeTrue();
    const noCode = {
      altKey: true, shiftKey: true, ctrlKey: false, metaKey: false, defaultPrevented: false,
      key: '!', code: undefined, target: null, preventDefault: jasmine.createSpy('preventDefault')
    } as unknown as KeyboardEvent;
    service.handle(noCode);
    expect(noCode.preventDefault).not.toHaveBeenCalled();
  });
});
