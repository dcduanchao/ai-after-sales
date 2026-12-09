package com.dc.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.dc.entity.Store;
import com.dc.service.StoreService;
import com.dc.mapper.StoreMapper;
import org.springframework.stereotype.Service;

/**
* @author duan
* @description 针对表【store(店铺)】的数据库操作Service实现
* @createDate 2026-12-09 17:29:52
*/
@Service
public class StoreServiceImpl extends ServiceImpl<StoreMapper, Store>
    implements StoreService{

}




