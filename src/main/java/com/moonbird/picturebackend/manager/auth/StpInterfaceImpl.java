package com.moonbird.picturebackend.manager.auth;

import cn.dev33.satoken.stp.StpInterface;
import com.moonbird.picturebackend.service.IdentityService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import java.util.List;

/** Resource permissions are checked with explicit IDs by ResourceAuthorizationService. */
@Component
@RequiredArgsConstructor
public class StpInterfaceImpl implements StpInterface {
    private final IdentityService identity;
    @Override public List<String> getPermissionList(Object loginId,String loginType) {
        return List.of();
    }
    @Override public List<String> getRoleList(Object loginId,String loginType) {
        var actor=identity.requireCurrent();
        if (!String.valueOf(actor.getId()).equals(String.valueOf(loginId))) return List.of();
        return List.of(actor.getRole());
    }
}
