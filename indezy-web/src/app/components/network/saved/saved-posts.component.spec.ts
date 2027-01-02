import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';

import { NetworkPost } from '../../../models';
import { NetworkService } from '../../../services/network/network.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { SavedPostsComponent } from './saved-posts.component';
import { stubNetworkNav } from '../nav/network-nav.stub';

describe('SavedPostsComponent', () => {
  let network: jasmine.SpyObj<NetworkService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  const post = (id: number, tags: string[] = []): NetworkPost => ({ id, text: `Post ${id}`, tags, createdAt: '2026-11-14T10:00:00', own: false,
    likes: 0, liked: false, comments: 0, commentsClosed: false, edited: false, bookmarked: true, repostOf: null, reposts: 0, repostsOff: false, kind: 'POST' as const, details: null, answerCommentId: null, poll: null, taken: null, reactions: [], myReaction: null, preview: null, author: { handle: 'leo_m', firstName: 'Léo',
      lastName: 'Martin', avatar: null, headline: null, stack: [], city: null, remote: false, availability: null, availabilityDate: null,
      languages: [], verified: false } });

  function create(): ComponentFixture<SavedPostsComponent> {
    network = jasmine.createSpyObj('NetworkService', ['saved', 'savedDocuments', 'deletePost']);
    network.saved.and.returnValue(of({ page: { posts: [post(2, ['kafka']), post(1)], page: 0, more: true }, tags: ['kafka', 'spark'] }));
    network.savedDocuments.and.returnValue(of({ documents: [], page: 0, more: false }));
    network.deletePost.and.returnValue(of(undefined));
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    const confirm = jasmine.createSpyObj<ConfirmDialogService>('ConfirmDialogService', ['confirm']);
    confirm.confirm.and.returnValue(of(true));
    TestBed.configureTestingModule({
      imports: [SavedPostsComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: NetworkService, useValue: network }, { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirm }]
    });
    stubNetworkNav(SavedPostsComponent);
    const fixture = TestBed.createComponent(SavedPostsComponent);
    fixture.detectChanges();
    return fixture;
  }

  it('lists the saved posts with their tags to filter by, pages through them and drops a post taken off', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelectorAll('[data-post]').length).toBe(2);
    expect(element.querySelector('[data-saved-tag="spark"]')).not.toBeNull();
    network.saved.and.returnValue(of({ page: { posts: [post(0)], page: 1, more: false }, tags: ['kafka', 'spark'] }));
    (element.querySelector('[data-saved-more]') as HTMLButtonElement).click();
    expect(network.saved).toHaveBeenCalledWith(null, 1);
    expect(component.posts.map(item => item.id)).toEqual([2, 1, 0]);
    network.saved.and.returnValue(of({ page: { posts: [post(2, ['kafka'])], page: 0, more: false }, tags: ['kafka', 'spark'] }));
    component.filter('kafka');
    expect(network.saved).toHaveBeenCalledWith('kafka', 0);
    expect(component.posts.map(item => item.id)).toEqual([2]);
    component.changed({ ...post(2), bookmarked: true });
    expect(component.posts.length).toBe(1);
    component.changed({ ...post(2), bookmarked: false, repostOf: null, reposts: 0, repostsOff: false, kind: 'POST' as const, details: null, answerCommentId: null, poll: null, taken: null, reactions: [], myReaction: null, preview: null });
    fixture.detectChanges();
    expect(element.querySelector('[data-saved-empty]')).not.toBeNull();
    network.saved.and.returnValue(throwError(() => new Error('down')));
    component.filter(null);
    expect(notifications.error).toHaveBeenCalledWith('network.savedPosts.loadError');
  });

  it('shows the documents of the saved posts alone, when asked', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const element: HTMLElement = fixture.nativeElement;
    const pdf = { id: 9, kind: 'DOCUMENT' as const, name: 'mission.pdf', contentType: 'application/pdf', size: 1024, alt: null, width: null,
      height: null, pages: 2, url: '/public/network-files/9/full', previewUrl: null };
    component.showDocuments(true);
    fixture.detectChanges();
    expect(element.querySelector('[data-saved-no-documents]')).not.toBeNull();
    network.savedDocuments.and.returnValue(of({ documents: [{ postId: 2, file: pdf }], page: 0, more: false }));
    component.loadDocuments(0);
    fixture.detectChanges();
    expect(component.documents.map(file => file.id)).toEqual([9]);
    expect(element.querySelector('[data-saved-document-list]')?.textContent).toContain('mission.pdf');
    expect(element.querySelector('[data-saved-doc-post="2"]')?.getAttribute('href')).toBe('/network/posts/2');
    expect(element.querySelector('app-post-card')).toBeNull();
    (element.querySelector('[data-saved-documents] button') as HTMLElement).click();
    fixture.detectChanges();
    expect(element.querySelector('app-post-card')).not.toBeNull();
  });

  it('leaves out the bar and the title once a tab of the reader\'s page', () => {
    network = jasmine.createSpyObj('NetworkService', ['saved']);
    network.saved.and.returnValue(of({ page: { posts: [], page: 0, more: false }, tags: [] }));
    TestBed.configureTestingModule({
      imports: [SavedPostsComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: NetworkService, useValue: network },
        { provide: NotificationService, useValue: jasmine.createSpyObj('NotificationService', ['error']) }]
    });
    stubNetworkNav(SavedPostsComponent);
    const fixture = TestBed.createComponent(SavedPostsComponent);
    fixture.componentRef.setInput('embedded', true);
    fixture.detectChanges();
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('[data-network-nav]')).toBeNull();
    expect(element.querySelector('app-page-header')).toBeNull();
    expect(element.querySelector('[data-saved-empty]')).not.toBeNull();
  });

  it('falls back to post documents before fetch, appends paged documents, handles load errors, and removes deleted posts', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const pdf1 = { id: 9, kind: 'DOCUMENT' as const, name: 'a.pdf', contentType: 'application/pdf', size: 100, alt: null, width: null,
      height: null, pages: 1, url: '/f/9', previewUrl: null };
    const img = { id: 10, kind: 'IMAGE' as const, name: 'b.png', contentType: 'image/png', size: 100, alt: null, width: 10,
      height: 10, pages: null, url: '/f/10', previewUrl: null };
    component.posts = [{ ...post(2), files: [pdf1, img] }, post(1)];
    expect(component.documents.map(f => f.id)).toEqual([9]);

    network.savedDocuments.and.returnValue(of({ documents: [{ postId: 2, file: pdf1 }], page: 0, more: true }));
    component.showDocuments(true);
    expect(component.savedDocs.length).toBe(1);
    const pdf2 = { ...pdf1, id: 11, name: 'b.pdf' };
    network.savedDocuments.and.returnValue(of({ documents: [{ postId: 1, file: pdf2 }], page: 1, more: false }));
    component.loadDocuments(1);
    expect(component.savedDocs.map(d => d.file.id)).toEqual([9, 11]);

    // Already loaded: showDocuments(true) does not re-fetch
    network.savedDocuments.calls.reset();
    component.showDocuments(true);
    expect(network.savedDocuments).not.toHaveBeenCalled();

    // Document load error and page > 0 saved error do not set loadFailed
    network.savedDocuments.and.returnValue(throwError(() => new Error('down')));
    component.loadDocuments(2);
    expect(notifications.error).toHaveBeenCalledWith('network.savedPosts.loadError');

    component.loadFailed = false;
    network.saved.and.returnValue(throwError(() => new Error('down')));
    component.load(1);
    expect(component.loadFailed).toBeFalse();

    // removed() and unbookmarking drop both post and its savedDocs
    component.removed(component.posts[0]);
    expect(component.posts.map(p => p.id)).toEqual([1]);
    expect(component.savedDocs.map(d => d.postId)).toEqual([1]);
  });
});
