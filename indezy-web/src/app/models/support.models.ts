/** What a request to support is about. */
export type SupportKind = 'PROBLEM' | 'FEATURE' | 'QUESTION' | 'ACCOUNT';

export const SUPPORT_KINDS: SupportKind[] = ['PROBLEM', 'FEATURE', 'QUESTION', 'ACCOUNT'];

/** The address visitors without an account write to, as the legal texts give it. */
export const CONTACT_ADDRESS = 'contact@swirlit.dev';

/** A visitor's message from the Contact page; `website` is the field hidden from people, null when left empty. */
export interface VisitorSupportRequest {
  email: string;
  kind: SupportKind;
  subject: string;
  description: string;
  language: 'FR' | 'EN';
  website: string | null;
}

/** A screenshot or a PDF sent with a request. */
export interface SupportAttachment {
  id: number;
  requestId: number;
  fileName: string;
  contentType: string;
  sizeBytes: number;
}

/** At most this many files go with a request, of this size each. */
export const SUPPORT_FILES_MAX = 3;
export const SUPPORT_FILE_MAX_BYTES = 5 * 1024 * 1024;

/** One message in a support request's thread (member follow-up or admin answer). */
export interface SupportMessage {
  id?: number | null;
  authorRole: 'MEMBER' | 'ADMIN';
  body: string;
  sentAt: string | null;
}

/** A member's request to support, with its answer and conversation thread once given. */
export interface SupportRequest {
  id: number;
  kind: SupportKind;
  subject: string;
  description: string;
  context: string | null;
  status: 'OPEN' | 'ANSWERED' | 'CLOSED';
  answer: string | null;
  createdAt: string;
  answeredAt: string | null;
  attachments: SupportAttachment[];
  messages?: SupportMessage[];
  version?: number;
}

/** A request as the administrators see it, with its author's address; no account for a visitor's, from the Contact page. */
export interface ReceivedSupportRequest {
  request: SupportRequest;
  userId: number | null;
  email: string | null;
}
