package com.sam.invest.system.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.system.controller.user.vo.UserPageReqVO;
import com.sam.invest.system.controller.user.vo.UserRespVO;
import com.sam.invest.system.controller.user.vo.UserSaveReqVO;

/**
 * 系统用户服务。
 */
public interface AdminUserService {

    PageResult<UserRespVO> getUserPage(UserPageReqVO pageReqVO);

    Long createUser(UserSaveReqVO reqVO);

    void updateUser(UserSaveReqVO reqVO);

    void updateUserStatus(Long id, Integer status);

    void resetPassword(Long id, String newPassword);
}
