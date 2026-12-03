package com.sam.invest.system.controller.dict;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.operlog.OperLog;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.system.controller.dict.vo.DictDataSaveReqVO;
import com.sam.invest.system.controller.dict.vo.DictTypePageReqVO;
import com.sam.invest.system.controller.dict.vo.DictTypeSaveReqVO;
import com.sam.invest.system.dal.dataobject.SysDictDataDO;
import com.sam.invest.system.dal.dataobject.SysDictTypeDO;
import com.sam.invest.system.service.AdminDictService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 数据字典。管理端点需字典权限；按编码取值（by-code）仅要求登录态，
 * 供各业务表单下拉消费（只读参考数据，全员可见）。
 */
@Tag(name = "数据字典")
@RestController
@RequestMapping("/system/dict")
@RequiredArgsConstructor
public class SysDictController {

    private final AdminDictService dictService;

    /* ---------- 字典类型 ---------- */

    @Operation(summary = "字典类型分页")
    @SaCheckPermission("system:dict:query")
    @GetMapping("/type/page")
    public CommonResult<PageResult<SysDictTypeDO>> getTypePage(@Valid DictTypePageReqVO pageReqVO) {
        return CommonResult.success(dictService.getTypePage(pageReqVO));
    }

    @Operation(summary = "创建字典类型")
    @SaCheckPermission("system:dict:save")
    @OperLog(module = "数据字典", operation = "创建字典类型")
    @PostMapping("/type/create")
    public CommonResult<Long> createType(@Valid @RequestBody DictTypeSaveReqVO reqVO) {
        return CommonResult.success(dictService.createType(reqVO));
    }

    @Operation(summary = "更新字典类型")
    @SaCheckPermission("system:dict:save")
    @OperLog(module = "数据字典", operation = "更新字典类型")
    @PutMapping("/type/update")
    public CommonResult<Void> updateType(@Valid @RequestBody DictTypeSaveReqVO reqVO) {
        dictService.updateType(reqVO);
        return CommonResult.success();
    }

    @Operation(summary = "删除字典类型（存在字典项时拒绝）")
    @SaCheckPermission("system:dict:save")
    @OperLog(module = "数据字典", operation = "删除字典类型")
    @DeleteMapping("/type/delete")
    public CommonResult<Void> deleteType(@RequestParam("id") Long id) {
        dictService.deleteType(id);
        return CommonResult.success();
    }

    /* ---------- 字典项 ---------- */

    @Operation(summary = "字典项列表（含停用项）")
    @SaCheckPermission("system:dict:query")
    @GetMapping("/data/list")
    public CommonResult<List<SysDictDataDO>> getDataList(@RequestParam("dictTypeId") Long dictTypeId) {
        return CommonResult.success(dictService.getDataList(dictTypeId));
    }

    @Operation(summary = "创建/更新字典项")
    @SaCheckPermission("system:dict:save")
    @OperLog(module = "数据字典", operation = "保存字典项")
    @PostMapping("/data/save")
    public CommonResult<Long> saveData(@Valid @RequestBody DictDataSaveReqVO reqVO) {
        return CommonResult.success(dictService.saveData(reqVO));
    }

    @Operation(summary = "删除字典项")
    @SaCheckPermission("system:dict:save")
    @OperLog(module = "数据字典", operation = "删除字典项")
    @DeleteMapping("/data/delete")
    public CommonResult<Void> deleteData(@RequestParam("id") Long id) {
        dictService.deleteData(id);
        return CommonResult.success();
    }

    @Operation(summary = "按编码取启用字典项（业务表单用，登录即可）")
    @GetMapping("/data/by-code")
    public CommonResult<List<SysDictDataDO>> getDataByCode(@RequestParam("code") String code) {
        return CommonResult.success(dictService.getEnabledDataByCode(code));
    }
}
