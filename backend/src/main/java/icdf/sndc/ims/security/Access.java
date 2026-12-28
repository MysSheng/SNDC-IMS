package icdf.sndc.ims.security;

import icdf.sndc.ims.user.Role;
import org.springframework.security.oauth2.jwt.Jwt;

/** 由 JWT 判斷角色；沒有 role 的舊 Token 一律視為沒有管理權限。 */
public final class Access {

    private Access() {}

    public static boolean isAdmin(Jwt jwt) {
        return jwt != null && Role.ADMIN.name().equals(jwt.getClaimAsString(JwtService.CLAIM_ROLE));
    }
}
