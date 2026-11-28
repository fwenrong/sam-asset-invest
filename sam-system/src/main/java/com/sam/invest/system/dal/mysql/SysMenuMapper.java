package com.sam.invest.system.dal.mysql;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.system.dal.dataobject.SysMenuDO;
import org.apache.ibatis.annotations.Mapper;

/**
 * 菜单 Mapper。
 */
@Mapper
public interface SysMenuMapper extends BaseMapper<SysMenuDO> {
}
