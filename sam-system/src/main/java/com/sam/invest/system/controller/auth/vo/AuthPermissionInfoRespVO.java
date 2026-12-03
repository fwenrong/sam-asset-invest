package com.sam.invest.system.controller.auth.vo;

import com.sam.invest.system.controller.menu.vo.MenuTreeRespVO;
import lombok.Builder;
import lombok.Data;

import java.util.List;
import java.util.Set;

@Data
@Builder
public class AuthPermissionInfoRespVO {

    private Long userId;
    private String username;
    private String nickname;

    /** 角色编码集合 */
    private Set<String> roles;

    /** 按钮级权限标识集合 */
    private Set<String> permissions;

    /** 导航菜单树 */
    private List<MenuTreeRespVO> menus;

    /** 安全状态：是否已启用 MFA */
    private Boolean mfaEnabled;
    /** 密码是否已过期或强制改密 */
    private Boolean passwordExpired;
    /** 密码是否临近过期 */
    private Boolean passwordExpiringSoon;
    /** 密码距过期剩余天数 */
    private Long passwordExpireDaysLeft;
    /** 是否必须修改密码 */
    private Boolean mustChangePassword;
}
