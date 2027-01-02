/** How a session was opened. */
/** How a session was opened; an emailed link is the email confirmation's or the password reset's. */
export type SignInMethod = 'PASSWORD' | 'KEYCLOAK' | 'REGISTRATION' | 'EMAIL_LINK';

export type AccountEventType = 'SIGNED_IN' | 'SIGN_IN_REFUSED' | 'SIGNED_OUT' | 'SESSION_REVOKED' | 'OTHER_SESSIONS_REVOKED' |
  'PASSWORD_CHANGED' | 'PASSWORD_RESET' | 'EMAIL_VERIFIED' | 'TWO_FACTOR_ENABLED' | 'TWO_FACTOR_DISABLED' | 'DATA_EXPORTED' | 'DATA_IMPORTED' | 'ACCOUNT_DISABLED' |
  'ACCOUNT_ENABLED' | 'ACCOUNT_DELETION_REQUESTED' | 'ACCOUNT_RESTORED' | 'API_TOKEN_CREATED' | 'API_TOKEN_REVOKED' | 'CONTACT_DATA_EXPORTED' | 'CONTACT_ERASED' | 'CONTACTS_ANONYMIZED' |
  'NETWORK_SANCTIONED';

/** A signed-in browser or device of the account. */
export interface AccountSession {
  id: number;
  method: SignInMethod;
  /** Browser and system, such as "Firefox on Windows"; null when the browser did not say. */
  device: string | null;
  createdAt: string;
  lastSeenAt: string | null;
  expiresAt: string;
  current: boolean;
  version?: number;
}

export interface AccountEvent {
  id: number;
  type: AccountEventType;
  /** The sign-in method, why a sign-in was refused, how many sessions ended, or the device of an ended session. */
  detail: string | null;
  device: string | null;
  occurredAt: string;
}

export interface AccountEventPage {
  events: AccountEvent[];
  total: number;
  page: number;
  size: number;
}

/** A part of the workspace a token may read; a token without any reads all of it. */
export type ApiTokenScope = 'OPPORTUNITIES' | 'MISSIONS' | 'CONTACTS' | 'INVOICES' | 'DOCUMENTS' | 'OFFERS'
  | 'BOOKINGS' | 'TEMPLATES' | 'PROFILE' | 'EXTENSION';

export const API_TOKEN_SCOPES: ApiTokenScope[] = ['OPPORTUNITIES', 'MISSIONS', 'CONTACTS', 'INVOICES', 'DOCUMENTS', 'OFFERS',
  'BOOKINGS', 'TEMPLATES', 'PROFILE', 'EXTENSION'];

/** A personal API token, as listed: the token itself is shown only when created. */
export interface ApiToken {
  id: number;
  name: string;
  /** The token's first characters, to tell it apart. */
  tokenStart: string;
  createdAt: string;
  lastUsedAt: string | null;
  expiresAt: string | null;
  /** Empty: the whole workspace. */
  scopes: ApiTokenScope[];
  version?: number;
}

export interface CreatedApiToken {
  token: ApiToken;
  secret: string;
}
