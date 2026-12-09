package com.dc.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.dc.entity.IdempotencyRecord;
import com.dc.service.IdempotencyRecordService;
import com.dc.mapper.IdempotencyRecordMapper;
import org.springframework.stereotype.Service;

/**
* @author duan
* @description 针对表【idempotency_record(接口幂等记录)】的数据库操作Service实现
* @createDate 2026-12-09 17:29:52
*/
@Service
public class IdempotencyRecordServiceImpl extends ServiceImpl<IdempotencyRecordMapper, IdempotencyRecord>
    implements IdempotencyRecordService{

}




