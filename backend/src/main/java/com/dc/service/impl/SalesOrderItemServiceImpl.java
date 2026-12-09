package com.dc.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.dc.entity.SalesOrderItem;
import com.dc.service.SalesOrderItemService;
import com.dc.mapper.SalesOrderItemMapper;
import org.springframework.stereotype.Service;

/**
* @author duan
* @description 针对表【sales_order_item(销售订单明细)】的数据库操作Service实现
* @createDate 2026-12-09 17:29:52
*/
@Service
public class SalesOrderItemServiceImpl extends ServiceImpl<SalesOrderItemMapper, SalesOrderItem>
    implements SalesOrderItemService{

}




