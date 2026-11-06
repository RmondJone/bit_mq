package com.bitmq.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bitmq.domain.entity.TradeOrder;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface TradeOrderMapper extends BaseMapper<TradeOrder> {
}
