package com.moonbird.picturebackend.config;

import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import org.apache.ibatis.reflection.MetaObject;
import org.springframework.stereotype.Component;
import java.util.Date;

@Component
public class AuditFieldHandler implements MetaObjectHandler {
    @Override public void insertFill(MetaObject object) {
        strictInsertFill(object,"createdAt",Date.class,new Date());
        strictInsertFill(object,"updatedAt",Date.class,new Date());
    }
    @Override public void updateFill(MetaObject object) {
        setFieldValByName("updatedAt",new Date(),object);
    }
}
