package com.sam.invest.system.service.scope;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sam.invest.system.dal.dataobject.FinLedgerBookDO;
import com.sam.invest.system.dal.dataobject.SysRoleDO;
import com.sam.invest.system.dal.dataobject.SysUserDO;
import com.sam.invest.system.dal.dataobject.SysUserRoleDO;
import com.sam.invest.system.dal.mysql.FinLedgerBookMapper;
import com.sam.invest.system.dal.mysql.SysRoleMapper;
import com.sam.invest.system.dal.mysql.SysUserMapper;
import com.sam.invest.system.dal.mysql.SysUserRoleMapper;
import com.sam.invest.system.enums.ErrorCodeConstants;
import com.sam.invest.system.service.DataScopeService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 基于角色与机构的数据权限隔离实现。
 */
@Service
@RequiredArgsConstructor
public class DataScopeServiceImpl implements DataScopeService {

    private final SysUserMapper userMapper;
    private final SysUserRoleMapper userRoleMapper;
    private final SysRoleMapper roleMapper;
    private final FinLedgerBookMapper bookMapper;

    @Override
    public DataScopeInfo getCurrentUserScope() {
        Long userId = safeLoginUserId();
        if (userId == null) {
            return DataScopeInfo.systemUnrestricted();
        }
        SysUserDO user = userMapper.selectById(userId);
        if (user == null) {
            return DataScopeInfo.systemUnrestricted();
        }
        String userOrg = normalizeOrg(user.getOrgCode());
        FinLedgerBookDO orgBook = bookMapper.selectActiveByOrgCode(userOrg);
        String userBook = orgBook != null && StringUtils.hasText(orgBook.getBookCode())
                ? orgBook.getBookCode() : DataScopeInfo.DEFAULT_BOOK;
        List<Long> roleIds = userRoleMapper.selectList(new LambdaQueryWrapper<SysUserRoleDO>()
                        .eq(SysUserRoleDO::getUserId, userId)).stream()
                .map(SysUserRoleDO::getRoleId).toList();
        if (roleIds.isEmpty()) {
            return DataScopeInfo.builder()
                    .userId(userId)
                    .username(user.getUsername())
                    .orgCode(userOrg)
                    .bookCode(userBook)
                    .dataScope(DataScopeInfo.SCOPE_SELF)
                    .allowedProductTypes(null)
                    .allowedBookCodes(Set.of(userBook))
                    .build();
        }
        List<SysRoleDO> roles = roleMapper.selectList(new LambdaQueryWrapper<SysRoleDO>()
                .in(SysRoleDO::getId, roleIds)
                .eq(SysRoleDO::getStatus, 0));
        if (roles.isEmpty()) {
            return DataScopeInfo.builder()
                    .userId(userId)
                    .username(user.getUsername())
                    .orgCode(userOrg)
                    .bookCode(userBook)
                    .dataScope(DataScopeInfo.SCOPE_SELF)
                    .allowedProductTypes(null)
                    .allowedBookCodes(Set.of(userBook))
                    .build();
        }

        // 多角色合并取最大权限并集（ALL > ORG > SELF）
        String bestScope = DataScopeInfo.SCOPE_SELF;
        boolean hasUnrestrictedProductRole = false;
        boolean hasUnrestrictedBookRole = false;
        Set<Integer> unionProductTypes = new HashSet<>();
        Set<String> unionBookCodes = new HashSet<>();
        for (SysRoleDO role : roles) {
            if ("super_admin".equals(role.getCode())) {
                bestScope = DataScopeInfo.SCOPE_ALL;
                hasUnrestrictedProductRole = true;
                hasUnrestrictedBookRole = true;
                break;
            }
            String roleScope = StringUtils.hasText(role.getDataScope())
                    ? role.getDataScope().trim().toUpperCase() : DataScopeInfo.SCOPE_ALL;
            if (scopeRank(roleScope) > scopeRank(bestScope)) {
                bestScope = roleScope;
            }
            if (!StringUtils.hasText(role.getScopeProductTypes())) {
                hasUnrestrictedProductRole = true;
            } else {
                for (String token : role.getScopeProductTypes().split(",")) {
                    String t = token.trim();
                    if (!t.isEmpty()) {
                        try {
                            unionProductTypes.add(Integer.parseInt(t));
                        } catch (NumberFormatException ignored) {
                        }
                    }
                }
            }
            if (!StringUtils.hasText(role.getScopeBookCodes())) {
                if (DataScopeInfo.SCOPE_ALL.equalsIgnoreCase(roleScope)) {
                    hasUnrestrictedBookRole = true;
                }
            } else {
                for (String bk : role.getScopeBookCodes().split(",")) {
                    String b = bk.trim().toUpperCase();
                    if (!b.isEmpty()) {
                        unionBookCodes.add(b);
                    }
                }
            }
        }
        Set<Integer> finalProductTypes = hasUnrestrictedProductRole || unionProductTypes.isEmpty()
                ? null : Collections.unmodifiableSet(unionProductTypes);
        Set<String> finalBookCodes = hasUnrestrictedBookRole
                ? null : (unionBookCodes.isEmpty() ? Set.of(userBook) : Collections.unmodifiableSet(unionBookCodes));

        return DataScopeInfo.builder()
                .userId(userId)
                .username(user.getUsername())
                .orgCode(userOrg)
                .bookCode(userBook)
                .dataScope(bestScope)
                .allowedProductTypes(finalProductTypes)
                .allowedBookCodes(finalBookCodes)
                .build();
    }

    @Override
    public void checkOrg(String orgCode) {
        DataScopeInfo scope = getCurrentUserScope();
        if (scope.isAllOrg()) {
            return;
        }
        if (!Objects.equals(scope.getOrgCode(), normalizeOrg(orgCode))) {
            throw ErrorCodeConstants.DATA_SCOPE_FORBIDDEN.exception();
        }
    }

    @Override
    public void checkOrgAndOwner(String orgCode, Long ownerUserId) {
        DataScopeInfo scope = getCurrentUserScope();
        if (scope.isAllOrg()) {
            return;
        }
        if (!Objects.equals(scope.getOrgCode(), normalizeOrg(orgCode))) {
            throw ErrorCodeConstants.DATA_SCOPE_FORBIDDEN.exception();
        }
        if (scope.isSelfOnly() && !Objects.equals(scope.getUserId(), ownerUserId)) {
            throw ErrorCodeConstants.DATA_SCOPE_FORBIDDEN.exception();
        }
    }

    @Override
    public void checkProductType(Integer productType) {
        DataScopeInfo scope = getCurrentUserScope();
        if (scope.isProductTypeRestricted()) {
            if (productType == null || !scope.getAllowedProductTypes().contains(productType)) {
                throw ErrorCodeConstants.DATA_SCOPE_FORBIDDEN.exception();
            }
        }
    }

    @Override
    public void checkProduct(String orgCode, Integer productType) {
        checkOrg(orgCode);
        checkProductType(productType);
    }

    @Override
    public String resolveOrgForWrite(String requestedOrgCode) {
        DataScopeInfo scope = getCurrentUserScope();
        if (!StringUtils.hasText(requestedOrgCode)) {
            return normalizeOrg(scope.getOrgCode());
        }
        String normalizedReq = normalizeOrg(requestedOrgCode);
        if (!scope.isAllOrg() && !Objects.equals(scope.getOrgCode(), normalizedReq)) {
            throw ErrorCodeConstants.DATA_SCOPE_FORBIDDEN.exception();
        }
        return normalizedReq;
    }

    @Override
    public void checkBook(String bookCode) {
        DataScopeInfo scope = getCurrentUserScope();
        if (!scope.isBookAllowed(bookCode)) {
            throw ErrorCodeConstants.DATA_SCOPE_FORBIDDEN.exception();
        }
    }

    @Override
    public String resolveBookForWrite(String requestedBookCode, String effectiveOrgCode) {
        DataScopeInfo scope = getCurrentUserScope();
        if (StringUtils.hasText(requestedBookCode)) {
            String normBook = requestedBookCode.trim().toUpperCase();
            if (!scope.isBookAllowed(normBook)) {
                throw ErrorCodeConstants.DATA_SCOPE_FORBIDDEN.exception();
            }
            return normBook;
        }
        String normOrg = normalizeOrg(effectiveOrgCode);
        FinLedgerBookDO orgBook = bookMapper.selectActiveByOrgCode(normOrg);
        if (orgBook != null && StringUtils.hasText(orgBook.getBookCode())) {
            return orgBook.getBookCode();
        }
        return StringUtils.hasText(scope.getBookCode()) ? scope.getBookCode() : DataScopeInfo.DEFAULT_BOOK;
    }

    private Long safeLoginUserId() {
        try {
            if (!StpUtil.isLogin()) {
                return null;
            }
            return StpUtil.getLoginIdAsLong();
        } catch (Exception ex) {
            return null;
        }
    }

    private int scopeRank(String scope) {
        return switch (scope) {
            case DataScopeInfo.SCOPE_ALL -> 3;
            case DataScopeInfo.SCOPE_ORG -> 2;
            default -> 1;
        };
    }

    public static String normalizeOrg(String orgCode) {
        return StringUtils.hasText(orgCode) ? orgCode.trim().toUpperCase() : DataScopeInfo.DEFAULT_ORG;
    }
}
