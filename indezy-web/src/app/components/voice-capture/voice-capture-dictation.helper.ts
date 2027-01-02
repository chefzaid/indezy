import { NgZone } from '@angular/core';
import { InteractionChannel, InteractionDirection, ProjectStatus, VoiceCommitRequest, VoiceParseResponse } from '../../models';

export interface SpeechRecognitionAlternativeLike {
  transcript: string;
}

export interface SpeechRecognitionResultLike {
  0: SpeechRecognitionAlternativeLike;
}

export interface SpeechRecognitionEventLike {
  resultIndex?: number;
  results: ArrayLike<SpeechRecognitionResultLike>;
}

export interface SpeechRecognitionLike {
  lang: string;
  continuous: boolean;
  interimResults: boolean;
  onresult: ((ev: SpeechRecognitionEventLike) => void) | null;
  onerror: (() => void) | null;
  onend: (() => void) | null;
  start(): void;
  stop(): void;
}

type SpeechRecognitionCtor = new () => SpeechRecognitionLike;

export function isVoiceSpeechSupported(): boolean {
  return typeof window !== 'undefined' && ('SpeechRecognition' in window || 'webkitSpeechRecognition' in window);
}

export function startVoiceDictation(
  lang: 'en-US' | 'fr-FR',
  zone: NgZone,
  callbacks: {
    getTranscript: () => string;
    setTranscript: (value: string) => void;
    setListening: (listening: boolean) => void;
  }
): SpeechRecognitionLike | null {
  const win = window as unknown as { SpeechRecognition?: SpeechRecognitionCtor; webkitSpeechRecognition?: SpeechRecognitionCtor };
  const Ctor = win.SpeechRecognition ?? win.webkitSpeechRecognition;
  if (!Ctor) {
    return null;
  }
  const rec = new Ctor();
  rec.lang = lang;
  rec.continuous = true;
  rec.interimResults = false;
  rec.onresult = (ev): void => {
    const start = Math.max(0, ev.resultIndex ?? 0);
    const parts: string[] = [];
    for (let i = start; i < ev.results.length; i++) {
      const text = ev.results[i]?.[0]?.transcript?.trim();
      if (text) {
        parts.push(text);
      }
    }
    if (!parts.length) {
      return;
    }
    zone.run(() => {
      const current = callbacks.getTranscript().trim();
      const next = (current ? current + ' ' : '') + parts.join(' ');
      callbacks.setTranscript(next.slice(0, 3000));
    });
  };
  rec.onerror = (): void => zone.run(() => callbacks.setListening(false));
  rec.onend = (): void => zone.run(() => callbacks.setListening(false));
  callbacks.setListening(true);
  rec.start();
  return rec;
}

export interface VoiceCommitState {
  existingClientId: number | null;
  companyName: string;
  companyCity: string;
  companyIsFinal: boolean;
  existingContactId: number | null;
  firstName: string;
  lastName: string;
  jobTitle: string;
  email: string;
  phone: string;
  includeProject: boolean;
  role: string;
  dailyRate: number | null;
  remoteDays: number | null;
  status: ProjectStatus;
  channel: InteractionChannel;
  direction: InteractionDirection;
  summary: string;
  nextActionOn: string;
  nextActionLabel: string;
  proposal: VoiceParseResponse | null;
}

export function buildVoiceCommitPayload(state: VoiceCommitState): VoiceCommitRequest {
  return {
    includeClient: state.existingClientId === null && !!state.companyName.trim(),
    existingClientId: state.existingClientId,
    companyName: state.companyName.trim() || null,
    companyCity: state.companyCity.trim() || null,
    companyIsFinal: state.companyIsFinal,
    includeContact: state.existingContactId === null && !!state.firstName.trim(),
    existingContactId: state.existingContactId,
    firstName: state.firstName.trim() || null,
    lastName: state.lastName.trim() || null,
    jobTitle: state.jobTitle.trim() || null,
    email: state.email.trim() || null,
    phone: state.phone.trim() || null,
    includeProject: state.includeProject,
    existingProjectId: state.proposal?.project.matchedProjectId ?? null,
    role: state.role.trim() || null,
    dailyRate: state.dailyRate,
    remoteDaysPerMonth: state.remoteDays,
    workCity: state.companyCity.trim() || state.proposal?.project.city?.trim() || null,
    startDate: state.proposal?.project.startDate ?? null,
    status: state.status,
    logInteraction: true,
    channel: state.channel,
    direction: state.direction,
    summary: state.summary.trim() || null,
    nextActionOn: state.nextActionOn.trim() || null,
    nextActionLabel: state.nextActionLabel.trim() || null
  };
}
