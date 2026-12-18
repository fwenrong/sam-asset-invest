package com.sam.invest.system.service;

import com.sam.invest.system.service.scope.DataScopeInfo;

/**
 * 数据权限隔离服务：按机构（org_code）、责任归属（owner_user_id）与产品线（product_type）校验与过滤读写。
 */
public interface DataScopeService {

    /** 解析当前登录用户的数据权限上下文；定时任务等无会话场景返回全权限 */
    DataScopeInfo getCurrentUserScope();

    /** 校验机构归属（用于无单独 ownerUserId 的业务表） */
    void checkOrg(String orgCode);

    /** 校验机构 + 归属经办人（客户等按个人维度的资源） */
    void checkOrgAndOwner(String orgCode, Long ownerUserId);

    /** 校验产品类型权限 */
    void checkProductType(Integer productType);

    /** 校验产品机构与产品线权限 */
    void checkProduct(String orgCode, Integer productType);

    /** 写操作规范化机构编码：非 ALL 权限禁止写入跨机构数据 */
    String resolveOrgForWrite(String requestedOrgCode);

    /** 校验独立财务账套访问权限（多法人隔离） */
    void checkBook(String bookCode);

    /** 解析写操作归属财务账套编码 */
    String resolveBookForWrite(String requestedBookCode, String effectiveOrgCode);
}
