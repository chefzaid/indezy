import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext, HttpErrorResponse } from '@angular/common/http';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { Observable, map, tap } from 'rxjs';
import { environment } from '../../../environments/environment';
import { AiAutopilotQueue, AiCvApproved, AiCvQuestion, AiCvRefine, AiCvReviewed, AiCvRewrite, AiCvStyle, AiSearchHit, AiApplicationPack, AiProfileImport, AiOfferBrief, AiAvailability, AiProspectionMessage, AiChatTurn, AiDebrief, AiFit, AiInterview, AiNegotiation, AiPolishTone, AiRateRequest, AiRateSuggestion, AiOfferVerdict, AiMessageDraft, AiMessageKind, AiModel, AiPosting, AiPreparedPack, AiTask, AiStatus, AiPackChannel, DocumentLanguage, InboxWatcher, KeptCvParagraph, KeptCvReview } from '../../models';
import { UserManagementService } from '../user-management/user-management.service';

/** The AI features: whether they can be used, the member's own key, and each feature. */
@Injectable({
  providedIn: 'root'
})
export class AiService {
  private readonly http = inject(HttpClient);
  private readonly userManagement = inject(UserManagementService, { optional: true });
  private readonly API_URL = `${environment.apiUrl}/ai`;

  status(): Observable<AiStatus> {
    return this.http.get<AiStatus>(`${this.API_URL}/status`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) })
      .pipe(tap(status => this.userManagement?.syncUserVersion(status?.userVersion)));
  }

  /** The offers the daily autopilot run triaged in the last day, worth applying to first, and whether it is on. */
  autopilot(): Observable<AiAutopilotQueue> {
    return this.http.get<AiAutopilotQueue>(`${this.API_URL}/autopilot`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** The autopilot-prepared application pack for a specific feed offer, or null when none exists. */
  autopilotPackForOffer(offerId: number): Observable<AiPreparedPack | null> {
    return this.http.get<AiPreparedPack>(`${this.API_URL}/autopilot/packs/by-offer/${offerId}`,
      { observe: 'response', context: new HttpContext().set(SILENT_HTTP_ERRORS, true) })
      .pipe(map(response => response.status === 204 ? null : response.body));
  }

  /** Sets aside an application the autopilot prepared. */
  dismissPack(id: number): Observable<void> {
    return this.http.delete<void>(`${this.API_URL}/autopilot/packs/${id}`);
  }

  /** Sends an autopilot draft (with optional edited subject/body) and marks it SENT on the server. */
  sendDraft(id: number, request: { subject?: string; body?: string; track?: boolean; copy?: boolean; dossier?: boolean; language?: DocumentLanguage }): Observable<unknown> {
    return this.http.post(`${this.API_URL}/autopilot/drafts/${id}/send`, request);
  }

  /** Sets aside a follow-up the autopilot drafted. */
  dismissDraft(id: number): Observable<void> {
    return this.http.delete<void>(`${this.API_URL}/autopilot/drafts/${id}`);
  }

  /** The member's inbox watcher address and the emails forwarded to it lately. */
  inboxWatcher(): Observable<InboxWatcher> {
    return this.http.get<InboxWatcher>(`${this.API_URL}/inbox-watcher`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** A new inbox watcher address; the previous one receives nothing from then on. */
  renewInboxAddress(version?: number): Observable<InboxWatcher> {
    const resolved = this.userManagement?.resolveUserVersion ? this.userManagement.resolveUserVersion(version) : version;
    const options = resolved !== undefined ? { params: { version: String(resolved) } } : {};
    return this.http.post<InboxWatcher>(`${this.API_URL}/inbox-watcher/address`, null, options)
      .pipe(tap({
        next: () => this.userManagement?.syncUserVersion(null),
        error: (err: { status?: number }) => { if (err?.status === 409) { this.userManagement?.syncUserVersion(null); } }
      }));
  }

  /** Pauses/disables the inbox watcher by clearing its private address. */
  disableInboxAddress(version?: number): Observable<InboxWatcher> {
    const resolved = this.userManagement?.resolveUserVersion ? this.userManagement.resolveUserVersion(version) : version;
    const options = resolved !== undefined ? { params: { version: String(resolved) } } : {};
    return this.http.delete<InboxWatcher>(`${this.API_URL}/inbox-watcher/address`, options)
      .pipe(tap({
        next: () => this.userManagement?.syncUserVersion(null),
        error: (err: { status?: number }) => { if (err?.status === 409) { this.userManagement?.syncUserVersion(null); } }
      }));
  }

  setKey(apiKey: string, model: AiModel | null, version?: number): Observable<AiStatus> {
    const resolved = this.userManagement?.resolveUserVersion ? this.userManagement.resolveUserVersion(version) : version;
    const payload = resolved !== undefined ? { apiKey, model, version: resolved } : { apiKey, model };
    return this.http.put<AiStatus>(`${this.API_URL}/key`, payload)
      .pipe(tap({
        next: saved => this.userManagement?.syncUserVersion(saved?.userVersion ?? null),
        error: (err: { status?: number }) => { if (err?.status === 409) { this.userManagement?.syncUserVersion(null); } }
      }));
  }

  /** The models the member's own key uses for some tasks; a task left out keeps the key's model or its own. */
  setTaskModels(models: Partial<Record<AiTask, AiModel>>, version?: number): Observable<AiStatus> {
    const resolved = this.userManagement?.resolveUserVersion ? this.userManagement.resolveUserVersion(version) : version;
    const payload = resolved !== undefined ? { models, version: resolved } : { models };
    return this.http.put<AiStatus>(`${this.API_URL}/key/models`, payload)
      .pipe(tap({
        next: saved => this.userManagement?.syncUserVersion(saved?.userVersion ?? null),
        error: (err: { status?: number }) => { if (err?.status === 409) { this.userManagement?.syncUserVersion(null); } }
      }));
  }

  removeKey(version?: number): Observable<AiStatus> {
    const resolved = this.userManagement?.resolveUserVersion ? this.userManagement.resolveUserVersion(version) : version;
    const options = resolved !== undefined ? { params: { version: String(resolved) } } : {};
    return this.http.delete<AiStatus>(`${this.API_URL}/key`, options)
      .pipe(tap({
        next: saved => this.userManagement?.syncUserVersion(saved?.userVersion ?? null),
        error: (err: { status?: number }) => { if (err?.status === 409) { this.userManagement?.syncUserVersion(null); } }
      }));
  }

  /** The text of a posting saved as a PDF, read on the server without AI, to check before reading it. */
  postingPdfText(file: File): Observable<{ text: string; cut: boolean }> {
    const form = new FormData();
    form.append('file', file);
    return this.http.post<{ text: string; cut: boolean }>(`${this.API_URL}/posting/pdf`, form);
  }

  /** A CV (PDF, Word or OpenDocument) read into the profile's fields with AI, nothing saved. */
  profileImport(file: File): Observable<AiProfileImport> {
    const form = new FormData();
    form.append('file', file);
    return this.http.post<AiProfileImport>(`${this.API_URL}/profile-import`, form);
  }

  /** The opportunities and notes that answer a question by its meaning, ten at most, each with why. */
  search(q: string): Observable<AiSearchHit[]> {
    return this.http.post<AiSearchHit[]>(`${this.API_URL}/search`, { q });
  }

  offerBrief(text: string): Observable<AiOfferBrief> {
    return this.http.post<AiOfferBrief>(`${this.API_URL}/offer-brief`, { text });
  }

  readPosting(text: string): Observable<AiPosting> {
    return this.http.post<AiPosting>(`${this.API_URL}/posting`, { text });
  }

  weigh(projectId: number, language: DocumentLanguage, priorities: string | null): Observable<AiFit> {
    return this.http.post<AiFit>(`${this.API_URL}/fit`, { projectId, language, priorities });
  }

  chatHistory(projectId: number): Observable<AiChatTurn[]> {
    return this.http.get<AiChatTurn[]>(`${this.API_URL}/chat/${projectId}`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  ask(projectId: number, text: string): Observable<AiChatTurn[]> {
    return this.http.post<AiChatTurn[]>(`${this.API_URL}/chat/${projectId}`, { text });
  }

  clearChat(projectId: number): Observable<void> {
    return this.http.delete<void>(`${this.API_URL}/chat/${projectId}`);
  }

  /** The verdict kept on an offer, null when none was asked yet. */
  offerVerdict(offerId: number): Observable<AiOfferVerdict | null> {
    return this.http.get<AiOfferVerdict | null>(`${this.API_URL}/offers/${offerId}/verdict`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  triageOffer(offerId: number, language: DocumentLanguage): Observable<AiOfferVerdict> {
    return this.http.post<AiOfferVerdict>(`${this.API_URL}/offers/${offerId}/verdict`, null, { params: { language } });
  }

  applicationPack(offerId: number, channel: AiPackChannel, language: DocumentLanguage): Observable<AiApplicationPack> {
    return this.http.post<AiApplicationPack>(`${this.API_URL}/offers/${offerId}/pack`, null, { params: { channel, language } });
  }

  projectApplicationPack(projectId: number, channel: AiPackChannel, language: DocumentLanguage): Observable<AiApplicationPack> {
    return this.http.post<AiApplicationPack>(`${this.API_URL}/projects/${projectId}/pack`, null, { params: { channel, language } });
  }

  /** What comes of an interview of the opportunity, read from the debrief written after it. */
  debrief(projectId: number, notes: string, language: DocumentLanguage): Observable<AiDebrief> {
    return this.http.post<AiDebrief>(`${this.API_URL}/interview/${projectId}/debrief`, { notes }, { params: { language } });
  }

  interview(projectId: number, language: DocumentLanguage): Observable<AiInterview> {
    return this.http.post<AiInterview>(`${this.API_URL}/interview/${projectId}`, null, { params: { language } });
  }

  negotiation(projectId: number, language: DocumentLanguage): Observable<AiNegotiation> {
    return this.http.post<AiNegotiation>(`${this.API_URL}/negotiation/${projectId}`, null, { params: { language } });
  }

  /** Each contact's own prospection message from the shared one, 20 contacts at most; nothing sent. */
  prospectionMessages(subject: string, body: string, contactIds: number[], language: DocumentLanguage): Observable<AiProspectionMessage[]> {
    return this.http.post<AiProspectionMessage[]>(`${this.API_URL}/prospection/messages`, { subject, body, contactIds, language });
  }

  /** The announcement of the next availability, drafted: nothing is posted. */
  availability(language: DocumentLanguage): Observable<AiAvailability> {
    return this.http.post<AiAvailability>(`${this.API_URL}/availability`, null, { params: { language } });
  }

  /** The message polished in the tone asked, its {{variables}} kept. */
  polish(subject: string, body: string, tone: AiPolishTone): Observable<AiMessageDraft> {
    return this.http.post<AiMessageDraft>(`${this.API_URL}/polish`, { subject, body, tone });
  }

  suggestRate(request: AiRateRequest): Observable<AiRateSuggestion> {
    return this.http.post<AiRateSuggestion>(`${this.API_URL}/rate`, request);
  }

  /** The whole CV rewritten; {@code fromFile}: the details the kept CV file states may be brought in. */
  rewriteCv(positioning: string, style: AiCvStyle, language: DocumentLanguage, fromFile = false): Observable<AiCvRewrite> {
    return this.http.post<AiCvRewrite>(`${this.API_URL}/cv/rewrite`, { positioning, style, language, ...(fromFile ? { fromFile } : {}) });
  }

  /** The dossier with the reviewed wording, as a PDF or, for {@code DOCX}, an editable Word document; no AI is asked. */
  rewrittenCv(reviewed: AiCvReviewed, layout: 'NAMED' | 'ANONYMOUS', language: DocumentLanguage, format: 'PDF' | 'DOCX' = 'PDF'): Observable<Blob> {
    return this.http.post(`${this.API_URL}/cv/pdf`, reviewed, { params: { layout, language, ...(format === 'DOCX' ? { format } : {}) },
      responseType: 'blob' });
  }

  /** Writes the approved headline, summary and past positions' descriptions to the profile. */
  approveCv(approved: AiCvApproved): Observable<void> {
    const resolved = this.userManagement?.resolveUserVersion ? this.userManagement.resolveUserVersion(approved.version) : approved.version;
    const { version: _stale, ...rest } = approved;
    const payload: AiCvApproved = resolved !== undefined ? { ...rest, version: resolved } : rest;
    return this.http.put<void>(`${this.API_URL}/cv/profile`, payload)
      .pipe(tap({
        next: () => this.userManagement?.syncUserVersion(null),
        error: (err: { status?: number }) => { if (err?.status === 409) { this.userManagement?.syncUserVersion(null); } }
      }));
  }




  /** The dossier tailored to an opportunity, block by block before and after, to review before downloading it. */
  reviewDossier(projectId: number, language: DocumentLanguage, fromFile = false): Observable<AiCvRewrite> {
    return this.http.post<AiCvRewrite>(`${this.API_URL}/dossier/${projectId}/review`, null,
      { params: { language, ...(fromFile ? { fromFile: 'true' } : {}) } });
  }

  /** The dossier tailored to an offer of the feed, block by block, the offer left out of the pipeline. */
  reviewOfferDossier(offerId: number, language: DocumentLanguage, fromFile = false): Observable<AiCvRewrite> {
    return this.http.post<AiCvRewrite>(`${this.API_URL}/offers/${offerId}/dossier/review`, null,
      { params: { language, ...(fromFile ? { fromFile: 'true' } : {}) } });
  }

  /**
   * The kept Word CV reworded for an opportunity, a feed offer, a pasted posting or a positioning, paragraph by paragraph;
   * names never reach the AI.
   */
  reviewKeptCv(target: { projectId: number } | { offerId: number } | { posting: string } | { positioning: string }): Observable<KeptCvReview> {
    if ('posting' in target) {
      return this.http.post<KeptCvReview>(`${this.API_URL}/kept-cv/posting/review`, { text: target.posting });
    }
    if ('positioning' in target) {
      return this.http.post<KeptCvReview>(`${this.API_URL}/kept-cv/positioning/review`, { positioning: target.positioning });
    }
    const path = 'projectId' in target ? `projects/${target.projectId}` : `offers/${target.offerId}`;
    return this.http.post<KeptCvReview>(`${this.API_URL}/kept-cv/${path}/review`, null);
  }

  /** The kept Word CV translated paragraph by paragraph, titles and lists too; names never reach the AI. */
  translateKeptCv(language: DocumentLanguage): Observable<KeptCvReview> {
    return this.http.post<KeptCvReview>(`${this.API_URL}/kept-cv/translate`, null, { params: { language } });
  }

  /** The kept Word CV with the paragraphs kept written in, its layout kept; no AI is asked. */
  keptCvDocx(paragraphs: KeptCvParagraph[]): Observable<Blob> {
    return this.http.post(`${this.API_URL}/kept-cv/docx`, { paragraphs }, { responseType: 'blob' });
  }

  /** The dossier tailored to a job posting pasted as text, block by block; nothing is kept. */
  reviewPostingDossier(text: string, language: DocumentLanguage, fromFile = false): Observable<AiCvRewrite> {
    return this.http.post<AiCvRewrite>(`${this.API_URL}/dossier/posting/review`, { text },
      { params: { language, ...(fromFile ? { fromFile: 'true' } : {}) } });
  }

  /** One block of the CV refined as asked, its locked phrases kept; refused (409) when the AI changed one. */
  refineCv(request: AiCvRefine): Observable<{ text: string }> {
    return this.http.post<{ text: string }>(`${this.API_URL}/cv/refine`, request);
  }

  /** Questions on the vague blocks, for the freelancer to answer with facts they know (at most five). */
  cvQuestions(blocks: { key: string; text: string }[], language: DocumentLanguage): Observable<AiCvQuestion[]> {
    return this.http.post<AiCvQuestion[]>(`${this.API_URL}/cv/questions`, { blocks, language });
  }

  draftMessage(projectId: number, kind: AiMessageKind, language: DocumentLanguage, notes: string | null): Observable<AiMessageDraft> {
    return this.http.post<AiMessageDraft>(`${this.API_URL}/message`, { projectId, kind, language, notes });
  }
}

/** The translation key telling why an AI request failed, from the server's message. */
export function aiErrorKey(error: HttpErrorResponse): string {
  return aiMessageKey(error.error?.message ?? '');
}

/** Why a posting's PDF could not be read: protected, without text (a scan), or not a PDF. */
export function postingPdfErrorKey(error: HttpErrorResponse): string {
  const message: string = error.error?.validationErrors?.file ?? error.error?.message ?? '';
  return message.includes('protected') ? 'ai.posting.pdfProtected' : message.includes('no text') ? 'ai.posting.pdfNoText' :
    'ai.posting.pdfUnreadable';
}

/** Why the kept Word CV could not be reworded or translated: no text for it, not a Word file; otherwise as {@link aiErrorKey}. */
export function keptCvErrorKey(error: HttpErrorResponse): string {
  const message: string = error.error?.message ?? '';
  if (message.includes('no text to translate')) {
    return 'ai.keptCv.noText';
  }
  if (message.includes('long enough')) {
    return 'ai.keptCv.noProse';
  }
  return message.includes('.docx') ? 'ai.keptCv.notWord' : aiErrorKey(error);
}

/** As {@link aiErrorKey} for a request answered with a file, whose error body comes as a blob. */
export async function aiBlobErrorKey(error: unknown): Promise<string> {
  const body = (error as HttpErrorResponse | null)?.error;
  if (!(body instanceof Blob)) {
    return aiMessageKey((body as { message?: string } | null)?.message ?? '');
  }
  try {
    return aiMessageKey((JSON.parse(await body.text()) as { message?: string }).message ?? '');
  } catch {
    return aiMessageKey('');
  }
}

function aiMessageKey(message: string): string {
  if (message.startsWith('AI is not available')) {
    return 'ai.errors.unavailable';
  }
  if (message.startsWith('Your AI allowance')) {
    return 'ai.errors.accountLimit';
  }
  if (message.startsWith("Indezy's AI allowance")) {
    return 'ai.errors.monthlyLimit';
  }
  if (message.startsWith('The AI declined')) {
    return 'ai.errors.declined';
  }
  if (message.startsWith('The AI key was refused')) {
    return 'ai.errors.keyRefused';
  }
  if (message.startsWith("The AI changed the message's variables")) {
    return 'ai.errors.variables';
  }
  if (message.startsWith('The AI changed a locked phrase')) {
    return 'ai.errors.locked';
  }
  if (message.startsWith('The AI answer was cut short')) {
    return 'ai.errors.tooLong';
  }
  return 'ai.errors.failed';
}
