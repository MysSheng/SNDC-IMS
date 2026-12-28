package icdf.sndc.ims.user;

import icdf.sndc.ims.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/** App 登入帳號。註冊需要團部通行碼，因此註冊的帳號都是 ADMIN。 */
@Entity
@Table(name = "users")
public class User extends BaseEntity {

    @Column(nullable = false, unique = true, length = 50)
    private String username;

    /** PIN 的安全雜湊值；絕不儲存明文、絕不回傳給 Client。 */
    @Column(name = "pin_hash", nullable = false, length = 100)
    private String pinHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Role role = Role.ADMIN;

    protected User() {}

    public User(String username, String pinHash) {
        this.username = username;
        this.pinHash = pinHash;
    }

    public String getUsername() { return username; }
    public String getPinHash() { return pinHash; }
    public Role getRole() { return role; }
}
