import { reactive } from 'vue';
import * as api from '../api/console';
import type { AdminSession, ApproverSession } from '../api/types';

export interface SessionState {
  admin: AdminSession | null;
  adminLoaded: boolean;
  approver: ApproverSession | null;
  approverLoaded: boolean;
}

export const session = reactive<SessionState>({
  admin: null,
  adminLoaded: false,
  approver: null,
  approverLoaded: false,
});

export async function ensureAdmin(force = false): Promise<AdminSession | null> {
  if (!force && session.adminLoaded) {
    return session.admin;
  }
  try {
    session.admin = await api.getAdminSession();
  } catch {
    session.admin = null;
  } finally {
    session.adminLoaded = true;
  }
  return session.admin;
}

export async function loginAdmin(
  username: string,
  password: string,
): Promise<AdminSession> {
  const result = await api.loginAdmin(username, password);
  session.admin = result;
  session.adminLoaded = true;
  return result;
}

export async function logoutAdmin(): Promise<void> {
  try {
    if (session.admin) {
      await api.logoutAdmin(session.admin.csrfToken);
    }
  } finally {
    session.admin = null;
    session.adminLoaded = true;
  }
}

export async function ensureApprover(force = false): Promise<ApproverSession | null> {
  if (!force && session.approverLoaded) {
    return session.approver;
  }
  try {
    session.approver = await api.getApproverSession();
  } catch {
    session.approver = null;
  } finally {
    session.approverLoaded = true;
  }
  return session.approver;
}

export async function loginApprover(
  username: string,
  password: string,
): Promise<ApproverSession> {
  const result = await api.loginApprover(username, password);
  session.approver = result;
  session.approverLoaded = true;
  return result;
}

export async function logoutApprover(): Promise<void> {
  try {
    if (session.approver) {
      await api.logoutApprover(session.approver.csrfToken);
    }
  } finally {
    session.approver = null;
    session.approverLoaded = true;
  }
}
