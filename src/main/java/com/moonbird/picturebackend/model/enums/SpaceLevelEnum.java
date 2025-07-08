package com.moonbird.picturebackend.model.enums;


import cn.hutool.core.util.ObjUtil;
import lombok.Getter;

/***
 * 构造枚举类：
 * 用于将 空间 进行分类
 * 不同的空间拥有不同的最大图片总大小和最大图片总数量
 * Values（）和 ValueOf（"COMMON"）的用法
 *
 */
@Getter
public enum SpaceLevelEnum {

    // 对空间进行分类: 横向是该类中的属性 ，竖向是分类情况
    COMMON("普通版", 0, 100, 100L * 1024 * 1024),
    PROFESSION("专业版", 1, 1000, 1000L * 1024 * 1024),
    FLAGSHIP("旗舰版", 2, 10000, 10000L * 1024 * 1024);

    // 对空间中的属性进行引入
    private String text;
    private int value;
    private long maxCount;
    private long maxSize;

    // 定义SpaceLevelEnum的属性
    private SpaceLevelEnum(String text, int value, long maxCount, long maxSize) {
        this.text = text;
        this.value = value;
        this.maxCount = maxCount;
        this.maxSize = maxSize;
    }


    /**
     * 定义使用枚举类的方法：根据value的不同获取不同的分类
     * SpaceLevelEnum.values()等价于上述的分类数组
     * 所以spaceLevelEnum处于循环中，spaceLevelEnum.value就是每一个分类中的value
     */
    public static SpaceLevelEnum getEnumByValue(int value) {
        if (ObjUtil.isEmpty(value)) return null;
        {
            for (SpaceLevelEnum spaceLevelEnum : SpaceLevelEnum.values()) {
                if (spaceLevelEnum.value == value) {
                    return spaceLevelEnum;
                }
            }
            return null;
        }
    }
}
