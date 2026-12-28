import { HttpInterceptorFn, HttpErrorResponse } from '@angular/common/http';
import { inject } from '@angular/core';
import { from, switchMap, catchError, throwError } from 'rxjs';
import { environment } from '../../../environments/environment';
import { AuthService } from '../services/auth.service';
import { SessionExpiredError } from '../services/keycloak.service';
import { NoticeService } from '../services/notice.service';
import { PermissionService } from '../services/permission.service';

export const authInterceptor: HttpInterceptorFn = (req, next) => {
  const auth = inject(AuthService);
  const permissions = inject(PermissionService);
  const notices = inject(NoticeService);

  return from(auth.getToken()).pipe(
    switchMap((token) => {
      // The panel sees products as stored: a running flash sale's price is for customers only,
      // so saving a product during a sale never keeps the sale's price.
      const headers: Record<string, string> = req.url.startsWith(environment.apiBaseUrl) ? { 'X-Erezer-Panel': 'admin' } : {};
      if (token) headers['Authorization'] = `Bearer ${token}`;
      const authReq = Object.keys(headers).length ? req.clone({ setHeaders: headers }) : req;
      return next(authReq);
    }),
    catchError((error: unknown) => {
      if (error instanceof SessionExpiredError) {
        // Already on the way to the login page (KeycloakService.getToken).
      } else if (error instanceof HttpErrorResponse && error.status === 401) {
        auth.login();
      } else if (error instanceof HttpErrorResponse && error.status === 403 && isRefusal(req.url)) {
        // Refused by the permission check. Say so plainly, and re-read
        // permissions in case they just changed, so the panel stops offering it.
        notices.show('error', 'Not allowed', error.error?.message ?? "You don't have permission for this.");
        permissions.refresh();
      }
      return throwError(() => error);
    })
  );
};

/**
 * A 403 from our backend for an action. /admin/me and /admin/permissions
 * answer 403 for logins that aren't staff; the "No access" page explains those.
 */
function isRefusal(url: string): boolean {
  return url.startsWith(environment.apiBaseUrl) && !/\/admin\/(me|permissions)(\?|$)/.test(url);
}
