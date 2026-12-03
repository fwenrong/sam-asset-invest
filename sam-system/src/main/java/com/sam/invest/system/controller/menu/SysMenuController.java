package com.sam.invest.system.controller.menu;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.operlog.OperLog;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.system.controller.menu.vo.MenuSaveReqVO;
import com.sam.invest.system.controller.menu.vo.MenuTreeRespVO;
import com.sam.invest.system.service.AdminMenuService;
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

@Tag(name = "菜单")
@RestController
@RequestMapping("/system/menu")
@RequiredArgsConstructor
public class SysMenuController {

    private final AdminMenuService menuService;

    @Operation(summary = "全量菜单树")
    @SaCheckPermission("system:menu:query")
    @GetMapping("/tree")
    public CommonResult<List<MenuTreeRespVO>> getMenuTree() {
        return CommonResult.success(menuService.getMenuTree());
    }

    @Operation(summary = "创建/更新菜单")
    @SaCheckPermission("system:menu:save")
    @OperLog(module = "系统菜单", operation = "保存菜单")
    @PostMapping("/save")
    public CommonResult<Long> saveMenu(@Valid @RequestBody MenuSaveReqVO reqVO) {
        return CommonResult.success(menuService.saveMenu(reqVO));
    }

    @Operation(summary = "删除菜单（有子级时拒绝）")
    @SaCheckPermission("system:menu:save")
    @OperLog(module = "系统菜单", operation = "删除菜单")
    @DeleteMapping("/delete")
    public CommonResult<Void> deleteMenu(@RequestParam("id") Long id) {
        menuService.deleteMenu(id);
        return CommonResult.success();
    }
}
