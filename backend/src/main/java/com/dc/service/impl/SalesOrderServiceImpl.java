package com.dc.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.dc.entity.SalesOrder;
import com.dc.service.SalesOrderService;
import com.dc.mapper.SalesOrderMapper;
import org.springframework.stereotype.Service;

/**
* @author duan
* @description 针对表【sales_order(销售订单)】的数据库操作Service实现
* @createDate 2026-12-09 17:29:52
*/
@Service
public class SalesOrderServiceImpl extends ServiceImpl<SalesOrderMapper, SalesOrder>
    implements SalesOrderService{

}




