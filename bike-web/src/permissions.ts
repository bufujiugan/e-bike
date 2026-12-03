export type PermissionContext = {
  roles: string[]
  permissions: string[]
  workstations: string[]
}

export function hasRole(context: PermissionContext | null | undefined, role: string): boolean {
  return Boolean(context?.roles.includes(role))
}

export function isSuperAdmin(context: PermissionContext | null | undefined): boolean {
  return hasRole(context, 'SUPER_ADMIN')
}

export function hasPermission(context: PermissionContext | null | undefined, permission: string): boolean {
  return isSuperAdmin(context) || Boolean(context?.permissions.includes(permission))
}

export function hasAnyPermission(context: PermissionContext | null | undefined, permissions: string[]): boolean {
  return isSuperAdmin(context) || permissions.some(permission => Boolean(context?.permissions.includes(permission)))
}

export function canReadPiPayments(context: (PermissionContext & { userType?: string }) | null): boolean {
  return hasPermission(context, 'PI_READ') && !hasRole(context, 'WEB_AGENT') && !hasRole(context, 'PDA_OPERATOR')
    && context?.userType !== 'AGENT' && context?.userType !== 'PDA_OPERATOR'
    && hasAnyPermission(context, ['PI_FINANCE_READ', 'PI_PAYMENT_CONFIRM', 'PI_RELEASE', 'PI_PAYMENT_REVERSE'])
}
