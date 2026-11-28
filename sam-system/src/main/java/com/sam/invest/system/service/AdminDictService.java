package com.sam.invest.system.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.system.controller.dict.vo.DictDataSaveReqVO;
import com.sam.invest.system.controller.dict.vo.DictTypePageReqVO;
import com.sam.invest.system.controller.dict.vo.DictTypeSaveReqVO;
import com.sam.invest.system.dal.dataobject.SysDictDataDO;
import com.sam.invest.system.dal.dataobject.SysDictTypeDO;

import java.util.List;

/**
 * 数据字典服务：字典类型与字典项的统一配置管理。
 */
public interface AdminDictService {

    /** 字典类型分页 */
    PageResult<SysDictTypeDO> getTypePage(DictTypePageReqVO pageReqVO);

    /** 创建字典类型（编码唯一） */
    Long createType(DictTypeSaveReqVO reqVO);

    /** 更新字典类型（编码唯一） */
    void updateType(DictTypeSaveReqVO reqVO);

    /** 删除字典类型：存在字典项时拒绝 */
    void deleteType(Long id);

    /** 指定类型的全部字典项（管理页，含停用项） */
    List<SysDictDataDO> getDataList(Long dictTypeId);

    /** 创建/更新字典项（同类型下存储值唯一） */
    Long saveData(DictDataSaveReqVO reqVO);

    /** 删除字典项 */
    void deleteData(Long id);

    /** 按编码取启用字典项（业务表单下拉用，登录即可访问） */
    List<SysDictDataDO> getEnabledDataByCode(String code);
}
