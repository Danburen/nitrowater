package cn.nitrowater.server.web.ui;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;

/** Helper for the browser surface, where admins may see every instance and users only their own. */
final class UiAccess {

    private UiAccess() {
    }

    /**
     * @param auth current session authentication
     * @return whether the caller is an admin (including super admin)
     */
    static boolean isAdmin(Authentication auth) {
        if (auth == null) {
            return false;
        }
        return auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(role -> "ROLE_ADMIN".equals(role) || "ROLE_SUPER_ADMIN".equals(role));
    }
}
