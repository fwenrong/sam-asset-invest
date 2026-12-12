package com.sam.invest.system.service.dict;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.system.controller.dict.vo.DictDataSaveReqVO;
import com.sam.invest.system.controller.dict.vo.DictTypePageReqVO;
import com.sam.invest.system.controller.dict.vo.DictTypeSaveReqVO;
import com.sam.invest.system.dal.dataobject.SysDictDataDO;
import com.sam.invest.system.dal.dataobject.SysDictTypeDO;
import com.sam.invest.system.dal.mysql.SysDictDataMapper;
import com.sam.invest.system.dal.mysql.SysDictTypeMapper;
import com.sam.invest.system.enums.ErrorCodeConstants;
import com.sam.invest.system.service.AdminDictService;
import com.sam.invest.system.service.manager.SystemAdminManager;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Objects;

import static com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem;

/**
 * 数据字典实现。
 *
 * <p>编码（code）是业务侧取值的契约键：创建后应避免随意改码；
 * 删除类型前必须先清空字典项，防止业务下拉静默失配。
 */
@Service
@RequiredArgsConstructor
public class AdminDictServiceImpl implements AdminDictService {

    private final SysDictTypeMapper typeMapper;
    private final SysDictDataMapper dataMapper;
    private final SystemAdminManager systemAdminManager;

    @Override
    public PageResult<SysDictTypeDO> getTypePage(DictTypePageReqVO pageReqVO) {
        Page<SysDictTypeDO> page = typeMapper.selectPage(new Page<>(pageReqVO.getPageNo(), pageReqVO.getPageSize()),
                new LambdaQueryWrapper<SysDictTypeDO>()
                        .and(StringUtils.hasText(pageReqVO.getKeyword()), w -> w
                                .like(SysDictTypeDO::getName, pageReqVO.getKeyword())
                                .or().like(SysDictTypeDO::getCode, pageReqVO.getKeyword()))
                        .eq(pageReqVO.getStatus() != null, SysDictTypeDO::getStatus, pageReqVO.getStatus())
                        .orderByAsc(SysDictTypeDO::getId));
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    @Override
    public Long createType(DictTypeSaveReqVO reqVO) {
        validateCodeUnique(null, reqVO.getCode());
        SysDictTypeDO type = new SysDictTypeDO();
        copyFromReq(reqVO, type);
        type.setStatus(reqVO.getStatus() == null ? 0 : reqVO.getStatus());
        type.setCreator(getUsernameOrSystem());
        type.setUpdater(getUsernameOrSystem());
        try {
            typeMapper.insert(type);
        } catch (DuplicateKeyException ex) {
            // uk_code 兜底并发创建
            throw ErrorCodeConstants.DICT_TYPE_CODE_DUPLICATE.exception();
        }
        return type.getId();
    }

    @Override
    public void updateType(DictTypeSaveReqVO reqVO) {
        SysDictTypeDO type = requireType(reqVO.getId());
        validateCodeUnique(type.getId(), reqVO.getCode());
        copyFromReq(reqVO, type);
        type.setStatus(reqVO.getStatus() == null ? type.getStatus() : reqVO.getStatus());
        type.setUpdater(getUsernameOrSystem());
        try {
            typeMapper.updateById(type);
        } catch (DuplicateKeyException ex) {
            throw ErrorCodeConstants.DICT_TYPE_CODE_DUPLICATE.exception();
        }
    }

    @Override
    public void deleteType(Long id) {
        requireType(id);
        Long dataCount = dataMapper.selectCount(new LambdaQueryWrapper<SysDictDataDO>()
                .eq(SysDictDataDO::getDictTypeId, id));
        if (dataCount != null && dataCount > 0) {
            throw ErrorCodeConstants.DICT_TYPE_HAS_DATA.exception();
        }
        systemAdminManager.deleteDictTypeAtomically(id);
    }

    @Override
    public List<SysDictDataDO> getDataList(Long dictTypeId) {
        requireType(dictTypeId);
        return dataMapper.selectList(new LambdaQueryWrapper<SysDictDataDO>()
                .eq(SysDictDataDO::getDictTypeId, dictTypeId)
                .orderByAsc(SysDictDataDO::getSort)
                .orderByAsc(SysDictDataDO::getId));
    }

    @Override
    public Long saveData(DictDataSaveReqVO reqVO) {
        if (reqVO.getId() == null) {
            SysDictTypeDO type = requireType(reqVO.getDictTypeId());
            validateValueUnique(type.getId(), reqVO.getValue(), null);
            SysDictDataDO data = new SysDictDataDO();
            data.setDictTypeId(type.getId());
            copyFromReq(reqVO, data);
            data.setStatus(reqVO.getStatus() == null ? 0 : reqVO.getStatus());
            data.setCreator(getUsernameOrSystem());
            data.setUpdater(getUsernameOrSystem());
            dataMapper.insert(data);
            return data.getId();
        }
        SysDictDataDO exists = dataMapper.selectById(reqVO.getId());
        if (exists == null) {
            throw ErrorCodeConstants.DICT_DATA_NOT_EXISTS.exception();
        }
        validateValueUnique(exists.getDictTypeId(), reqVO.getValue(), reqVO.getId());
        // 字典项不允许跨类型漂移：更新时保持原 dictTypeId，仅忽略请求值
        copyFromReq(reqVO, exists);
        exists.setDictTypeId(exists.getDictTypeId());
        exists.setStatus(reqVO.getStatus() == null ? exists.getStatus() : reqVO.getStatus());
        exists.setUpdater(getUsernameOrSystem());
        dataMapper.updateById(exists);
        return exists.getId();
    }

    @Override
    public void deleteData(Long id) {
        SysDictDataDO data = dataMapper.selectById(id);
        if (data == null) {
            throw ErrorCodeConstants.DICT_DATA_NOT_EXISTS.exception();
        }
        dataMapper.deleteById(id);
    }

    @Override
    public List<SysDictDataDO> getEnabledDataByCode(String code) {
        SysDictTypeDO type = typeMapper.selectOne(new LambdaQueryWrapper<SysDictTypeDO>()
                .eq(SysDictTypeDO::getCode, code)
                .eq(SysDictTypeDO::getStatus, 0));
        if (type == null) {
            return List.of();
        }
        return dataMapper.selectList(new LambdaQueryWrapper<SysDictDataDO>()
                .eq(SysDictDataDO::getDictTypeId, type.getId())
                .eq(SysDictDataDO::getStatus, 0)
                .orderByAsc(SysDictDataDO::getSort)
                .orderByAsc(SysDictDataDO::getId));
    }

    private void copyFromReq(DictTypeSaveReqVO reqVO, SysDictTypeDO type) {
        type.setName(reqVO.getName());
        type.setCode(reqVO.getCode());
        type.setRemark(reqVO.getRemark());
    }

    private void copyFromReq(DictDataSaveReqVO reqVO, SysDictDataDO data) {
        data.setDictTypeId(reqVO.getDictTypeId());
        data.setLabel(reqVO.getLabel());
        data.setValue(reqVO.getValue());
        data.setSort(reqVO.getSort() == null ? 0 : reqVO.getSort());
        data.setRemark(reqVO.getRemark());
    }

    private SysDictTypeDO requireType(Long id) {
        SysDictTypeDO type = typeMapper.selectById(id);
        if (type == null) {
            throw ErrorCodeConstants.DICT_TYPE_NOT_EXISTS.exception();
        }
        return type;
    }

    private void validateCodeUnique(Long excludeId, String code) {
        SysDictTypeDO same = typeMapper.selectOne(new LambdaQueryWrapper<SysDictTypeDO>()
                .eq(SysDictTypeDO::getCode, code));
        if (same != null && !Objects.equals(same.getId(), excludeId)) {
            throw ErrorCodeConstants.DICT_TYPE_CODE_DUPLICATE.exception();
        }
    }

    /** 同一类型下存储值唯一（逻辑删除位除外，MyBatis-Plus 自动过滤 deleted） */
    private void validateValueUnique(Long dictTypeId, String value, Long excludeId) {
        SysDictDataDO same = dataMapper.selectOne(new LambdaQueryWrapper<SysDictDataDO>()
                .eq(SysDictDataDO::getDictTypeId, dictTypeId)
                .eq(SysDictDataDO::getValue, value));
        if (same != null && !Objects.equals(same.getId(), excludeId)) {
            throw ErrorCodeConstants.DICT_DATA_VALUE_DUPLICATE.exception();
        }
    }
}
