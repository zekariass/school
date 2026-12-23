import type { SessionEndReason } from '@/lib/auth/session-events';

import type { AccessKind } from './me-roles';
import type { SignInMethod } from './sign-in-method';
import { normalizeRoles, resolveActiveRole, type Role, type SessionStatus } from './roles';

/** Who is signed in, as far as the shell needs it. */
export interface SessionProfile {
  displayName: string;
  accessKind: AccessKind;
  /** From `GET /me`: an administrator chose the password (U-13); the app asks for the person's own before anything else. */
  mustChangePassword?: boolean;
  /** From `GET /me.secondFactor` (U-51): the role needs a second factor that is not set up; it is set up on the web first. */
  secondFactorSetupNeeded?: boolean;
}

export interface SessionState {
  status: SessionStatus;
  roles: Role[];
  activeRole: Role | null;
  /** True for the in-memory dev role previewer: no tokens, never persisted. */
  preview: boolean;
  /** The signed-in account; null for signed-out and for the dev preview. */
  profile: SessionProfile | null;
  /** Why the last session ended without the user asking (shown once on the sign-in screen). */
  endReason: SessionEndReason | null;
  /** How the current or last session was started; kept after sign-out to route back to the right screen. */
  signInMethod: SignInMethod | null;
  /** A teacher opened the app with no connection: this is the last session the server confirmed, not yet renewed. */
  offline: boolean;
}

export const INITIAL_SESSION: SessionState = {
  status: 'loading',
  roles: [],
  activeRole: null,
  preview: false,
  profile: null,
  endReason: null,
  signInMethod: null,
  offline: false,
};

export type SessionAction =
  | {
      type: 'restored';
      roles: readonly unknown[];
      preferredRole?: Role | null;
      profile?: SessionProfile;
      signInMethod?: SignInMethod | null;
      /** Restored from the remembered profile because the server could not be reached. */
      offline?: boolean;
    }
  | {
      type: 'signedIn';
      roles: readonly unknown[];
      preferredRole?: Role | null;
      profile?: SessionProfile;
      signInMethod?: SignInMethod | null;
    }
  | { type: 'setActiveRole'; role: Role }
  | { type: 'signedOut'; reason?: SessionEndReason; signInMethod?: SignInMethod | null }
  | { type: 'unreachable' }
  | { type: 'dismissEndReason' }
  /** The person chose their own password (`PUT /me/password` succeeded). */
  | { type: 'passwordChanged' }
  | { type: 'startPreview'; role: Role; roles: readonly Role[] };

export function sessionReducer(state: SessionState, action: SessionAction): SessionState {
  switch (action.type) {
    case 'restored':
    case 'signedIn': {
      const roles = normalizeRoles(action.roles);
      const activeRole = resolveActiveRole(roles, action.preferredRole);
      const profile = action.profile ?? null;
      // No usable role and no known account: nothing to show, treat it as signed out.
      // With a known account the user is signed in without a shell (`no-app-role` screen).
      if (!activeRole && !profile) {
        return { ...INITIAL_SESSION, status: 'signedOut', signInMethod: action.signInMethod ?? state.signInMethod };
      }
      return {
        status: 'signedIn',
        roles,
        activeRole,
        preview: false,
        profile,
        endReason: null,
        signInMethod: action.signInMethod ?? state.signInMethod,
        offline: action.type === 'restored' && action.offline === true,
      };
    }
    case 'setActiveRole':
      if (state.status !== 'signedIn' || !state.roles.includes(action.role)) return state;
      return { ...state, activeRole: action.role };
    case 'signedOut':
      return {
        ...INITIAL_SESSION,
        status: 'signedOut',
        endReason: action.reason ?? null,
        signInMethod: action.signInMethod ?? state.signInMethod,
      };
    case 'unreachable':
      return { ...INITIAL_SESSION, status: 'unreachable', signInMethod: state.signInMethod };
    case 'dismissEndReason':
      return state.endReason ? { ...state, endReason: null } : state;
    case 'passwordChanged':
      return state.profile?.mustChangePassword ? { ...state, profile: { ...state.profile, mustChangePassword: false } } : state;
    case 'startPreview': {
      const roles = normalizeRoles(action.roles);
      if (!roles.includes(action.role)) return state;
      return { status: 'signedIn', roles, activeRole: action.role, preview: true, profile: null, endReason: null, signInMethod: null, offline: false };
    }
  }
}
