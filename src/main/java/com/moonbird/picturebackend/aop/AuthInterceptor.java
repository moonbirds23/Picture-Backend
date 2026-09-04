package com.moonbird.picturebackend.aop;

import com.moonbird.picturebackend.annotation.AuthCheck;
import com.moonbird.picturebackend.exception.BusinessException;
import com.moonbird.picturebackend.exception.ErrorCode;
import com.moonbird.picturebackend.exception.ThrowUtils;
import com.moonbird.picturebackend.model.entity.User;
import com.moonbird.picturebackend.model.enums.UserRoleEnum;
import com.moonbird.picturebackend.service.UserService;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;

@Aspect
@Component
public class AuthInterceptor {

    @Resource
    private UserService userService;

    /**
     * 执行拦截
     * 1.所有人使用：无注解,不会进行拦截
     * 2.用户能使用：mustRoleEnum == null
     * * @AthCheck
     * 3.管理员才能使用：mustRoleEnum == admin
     * * @AuthCheck(mustRole = UserConstant.ADMIN_ROLE)
     *
     * @param joinPoint 切入点
     * @param authCheck 权限校验注解
     */
    @Around("@annotation(authCheck)")
    public Object doInterceptor(ProceedingJoinPoint joinPoint, AuthCheck authCheck) throws Throwable {
        //1.获取该拦截方法的注解信息：userRoleEnum
        String mustRole = authCheck.mustRole();
        UserRoleEnum mustRoleEnum = UserRoleEnum.getEnumByValue(mustRole);

        //2.获取当前的对象权限：userRoleEnum（验证该用户是否进行登录，如果未登录则禁止访问该方法）
        RequestAttributes requestAttributes = RequestContextHolder.currentRequestAttributes();
        HttpServletRequest request = ((ServletRequestAttributes) requestAttributes).getRequest();
        User loginUser = userService.getLoginUser(request);
        UserRoleEnum userRoleEnum = "ADMIN".equals(loginUser.getRole()) ? UserRoleEnum.ADMIN : UserRoleEnum.USER;

        //3.对注解与当前对象权限（确定是登录用户）进行分类讨论：
        // mustRole：null或者是admin
        if (mustRole == null) {
            //当注解信息为默认Null时，说明该方法是登录用户就可以使用，直接放行
            return joinPoint.proceed();
        }
        //需要对用户权限（确定是登录用户）与该注解信息继续判断：
        //当该用户为非admin则禁止访问该方法(并确保注解信息为admin)
        ThrowUtils.throwIf(!UserRoleEnum.ADMIN.equals(userRoleEnum)
                           && UserRoleEnum.ADMIN.equals(mustRoleEnum), new BusinessException(ErrorCode.NO_AUTH_ERROR));
        //当该用户为admin则放行
        return joinPoint.proceed();
    }
}
