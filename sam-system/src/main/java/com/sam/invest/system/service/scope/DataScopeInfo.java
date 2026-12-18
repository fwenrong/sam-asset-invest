package com.sam.invest.system.service.scope;

import lombok.Builder;
import lombok.Data;

import java.util.Set;

/**
 * 当前操作员的数据权限上下文。
 */
@Data
@Builder
public class DataScopeInfo {

    public static final String SCOPE_ALL = "ALL";
    public static final String SCOPE_ORG = "ORG";
    public static final String SCOPE_SELF = "SELF";
    public static final String DEFAULT_ORG = "HQ";
    public static final String DEFAULT_BOOK = "BOOK-HQ";

    private Long userId;
    private String username;
    private String orgCode;
    /** 当前用户所属机构默认财务账套编码 */
    private String bookCode;
    /** 生效范围：ALL / ORG / SELF */
    private String dataScope;
    /** 允许访问的产品类型集合；null 或空表示不限产品线 */
    private Set<Integer> allowedProductTypes;
    /** 允许访问的独立账套编码集合；null 或空表示按默认账套或全权限 */
    private Set<String> allowedBookCodes;

    /** 系统任务（无登录上下文）使用 */
    public static DataScopeInfo systemUnrestricted() {
        return DataScopeInfo.builder()
                .userId(null)
                .username("system")
                .orgCode(DEFAULT_ORG)
                .bookCode(DEFAULT_BOOK)
                .dataScope(SCOPE_ALL)
                .allowedProductTypes(null)
                .allowedBookCodes(null)
                .build();
    }

    public boolean isAllOrg() {
        return SCOPE_ALL.equalsIgnoreCase(dataScope);
    }

    public boolean isSelfOnly() {
        return SCOPE_SELF.equalsIgnoreCase(dataScope);
    }

    public boolean isProductTypeRestricted() {
        return allowedProductTypes != null && !allowedProductTypes.isEmpty();
    }

    public boolean isBookRestricted() {
        return !isAllOrg() && allowedBookCodes != null && !allowedBookCodes.isEmpty();
    }

    public boolean isBookAllowed(String targetBookCode) {
        if (isAllOrg()) {
            return true;
        }
        String norm = (targetBookCode == null || targetBookCode.isBlank()) ? DEFAULT_BOOK : targetBookCode.trim().toUpperCase();
        if (allowedBookCodes != null && !allowedBookCodes.isEmpty()) {
            return allowedBookCodes.contains(norm);
        }
        String own = (bookCode == null || bookCode.isBlank()) ? DEFAULT_BOOK : bookCode.trim().toUpperCase();
        return own.equals(norm);
    }
}
