# 01250520 Picture-Backend

> 历史学习笔记：以下 Java 8、Spring Boot 2、MySQL 和 Knife4j 配置只记录早期实现，不能作为当前运行说明。当前项目使用 Java 21、Spring Boot 3.5、PostgreSQL 与 Flyway，实际配置以 `pom.xml` 和 `src/main/resources/application.yml` 为准。

环境准备：

* MySQL推荐使用 8.x 版本，或者 5.7 版本
* JDK版本不能超过17，推荐使用11
* 项目选择 JAVA8
* 使用SpringBoot 2.7.6 版本

项目链接：[智能协同云图库项目教程 - 编程导航教程 - 做您编程学习路上的导航员](https://www.codefather.cn/course/1864210260732116994?contentType=text&tabKey=list)

## 0520 0521:

### **内容：项目初始化**

#### 1.环境配置：

创建application.yml文件 src/main/resources/application.yml

当存在两份环境文件定义服务端口时，有优先级。

```
server:
  port: 8123                 # 服务端口改为 8123
  servlet:
    context-path: /api        # 所有接口路径以 /api 开头

spring:
  application:
    name: moonBird23-picture-backend  # 应用名称（用于服务注册、监控等）

  datasource:
    driver-class-name: com.mysql.cj.jdbc.Driver
    url: jdbc:mysql://localhost:3306/Picture_Backend # 本地 MySQL 数据库
    username: root
    password: 1234
```

* sever:
  定义服务接口port:8123
  此时浏览器中对网址：[http://localhost:8123/api/]() 进行访问
* MySQL
  定义MySQL的环境配置，此处可以先在IDEA中对数据库进行连接，其中可以查询到url

---

此处我创建了两个环境配置：其中分别都定义了接口，一个为8123，一个为8080（默认环境）.运行服务时实际为8080端口，因为后者环境配置优先级高。解决：删除了后者的环境配置（默认）。

---

#### 2.整合依赖：

整合常用项目的依赖：

1.MyBatis Plus 数据库操作文档：[快速开始 | MyBatis-Plus](https://baomidou.com/getting-started/#spring-boot2)
添加依赖：

```
<dependency>
            <groupId>com.baomidou</groupId>
            <artifactId>mybatis-plus-boot-starter</artifactId>
            <version>3.5.12</version>
        </dependency>
```

注意：

移除 MyBatis 相关依赖在项目中创建Mapper文件

并且在启动类中添加扫描Mapperr的注解 `@MapperScan`

MyBatis Plus环境配置：开启日志和逻辑删除功能

```
mybatis-plus:
  configuration:
    # MyBatis 配置
    map-underscore-to-camel-case: false
    # 仅在开发环境打印日志
    log-impl: org.apache.ibatis.logging.stdout.StdOutImpl
    #逻辑删除
  global-config:
    db-config:
      logic-delete-field: isDelete
      logic-delete-value: 1
      logic-not-delete-value: 0
```

2.Hutool 文档：[简介 | Hutool](https://doc.hutool.cn/pages/index/#%F0%9F%8D%8Amaven)

添加依赖：

```
<dependency>
            <groupId>cn.hutool</groupId>
            <artifactId>hutool-all</artifactId>
            <version>5.8.38</version>
        </dependency>
```

3.Knife4j 接口文档 ：[简介 | Hutool](https://doc.hutool.cn/pages/index/#%F0%9F%8D%8Amaven)

```
<dependency>
            <groupId>com.github.xiaoymin</groupId>
            <artifactId>knife4j-openapi2-spring-boot-starter</artifactId>
            <version>4.4.0</version>
        </dependency>
```

Knife4j环境配置：

```
knife4j:
  enable: true
  openapi:
    title: 接口文档
    version: 1.0
    group:
      default:
        group-name: 默认分组
        api-rule: package
        api-rule-resources:
          - com.moonbird.picturebackend.controller
```

4.AOP切面编程：

```
<dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-aop</artifactId>
        </dependency>
```

---

后续需要：添加更多依赖以及各依赖的功能使用场景

---

#### 3.通用基础代码：

##### 1.自定义异常

com.moonbird.picturebackend.exception

* ErrorCode
    * 自定义常见异常
    * 状态码与对应的报错信息
* BusinessException
    * 一般不会直接抛出内置的异常RuntimeException
    * 自定义异常来定制化输出错误信息
* ThrowUtils
    * 抛出异常工具
    * 方便抛出异常，类似断言类，简化异常抛出时的代码

##### 2.响应包装类

接口响应一般返回调用码，数据，调用信息，将这些返回结果进行统一的封装。

并且定义ResultUtils进行对该类进行返回，简化调用。

com.moonbird.picturebackend.common.BaseResponse

* BaseResponse
    * 全局响应封装类
    * 返回响应码、响应数据、响应信息，其中数据类型并不清楚，需要用T来表示
* ResultUtils
    * 响应结果封装
    * 简化调用，返回BaseResponse时不用在new新对象

##### 3.全局异常处理器：

com.moonbird.picturebackend.exception.GlobalExceptionHandler

GlobalExceptionHandler

* 防止意料之外的异常，利用AOP切面对全局业务异常和RuntimeException异常进行捕获
* 可以避免返回给前端的信息错乱

##### 4.请求包装类

处理前端请求如：分页、删除某一条数据

com.moonbird.picturebackend.common

* PageRequest
    * 接收页号、页面大小、排序字段、排序顺序参数；
* DeleteRequest
    * 接收删除数据的id作为参数

##### 5.全局跨域配置

跨域：浏览器访问的URL（前端地址）和后端接口地址的域名（端口号如8080）不一致导致，浏览器为了安全默认禁止跨域请求访问。

新建config包，建立全局跨域配置代码。

com.moonbird.picturebackend.config.CorsConfig

## 0521 0522：

### 内容：用户模块设计

#### 1.MyBatis-Plus框架的使用：

MyBatis-Plus 提供了非常丰富的 **基础 CRUD 操作**，多数通过继承 `IService<T>` 或 `ServiceImpl<T>` 实现，以下是其常用方法汇总：

| 操作   | 封装方法                    | 示例                                  |
|------|-------------------------|-------------------------------------|
| 单条插入 | `save()`                | `userService.save(user)`            |
| 批量插入 | `saveBatch()`           | `userService.saveBatch(list)`       |
| 主键删除 | `removeById(id)`        | `userService.removeById(1L)`        |
| 条件删除 | `remove(wrapper)`       | `userService.remove(wrapper)`       |
| 主键更新 | `updateById(user)`      | `userService.updateById(user)`      |
| 条件更新 | `update(null, wrapper)` | `userService.update(null, wrapper)` |
| 主键查询 | `getById(id)`           | `userService.getById(1L)`           |
| 条件查询 | `list(wrapper)`         | `userService.list(wrapper)`         |
| 分页查询 | `page(page, wrapper)`   | `userService.page(page, wrapper)`   |

##### 1.增删改查更新

* 增：

  ```
  // 保存单个对象
  userService.save(user);

  // 批量插入
  userService.saveBatch(List<User> list);
  userService.saveBatch(List<User> list, int batchSize);  // 分批插入

  ```
* 删
* ```
  // 根据 ID 删除
  userService.removeById(id);

  // 批量删除
  userService.removeByIds(Arrays.asList(1, 2, 3));

  // 根据条件删除
  QueryWrapper<User> wrapper = new QueryWrapper<>();
  wrapper.eq("name", "张三");
  userService.remove(wrapper);

  ```
* 改

  ```
  // 根据 ID 更新
  userService.updateById(user);

  // 条件更新
  UpdateWrapper<User> wrapper = new UpdateWrapper<>();
  wrapper.eq("name", "张三").set("age", 30);
  userService.update(null, wrapper);
  //或者
  User user = new User();
  user.setAge(25);
  wrapper.eq("name","张三");
  userService.update(user,wrapper);
  user是修改内容的地方，wrapper是修改的条件，满足该条件的数据进行修改

  // 批量更新（较少使用）
  userService.updateBatchById(List<User> list);

  ```
* 查

  ```


  // 根据 ID 查询
  User user = userService.getById(id);

  // 查询全部
  List<User> list = userService.list();

  // 条件查询
  QueryWrapper<User> wrapper = new QueryWrapper<>();
  wrapper.ge("age", 18).like("name", "张");
  List<User> users = userService.list(wrapper);

  // 查询一个
  User user = userService.getOne(wrapper, false); // 第二个参数 true 表示必须唯一
  //throwEx = true：表示如果查出多条记录，立即抛出异常
  //falase 表示随机来一条

  // 查询总数
  int count = userService.count();  // 全部
  int count = userService.count(wrapper);  // 条件

  // 分页查询
  Page<User> page = new Page<>(1, 10);
  IPage<User> result = userService.page(page, wrapper);

  ```

##### 2.Wrapper 的使用详解

* QueryWrapper

  ```

  QueryWrapper<User> wrapper = new QueryWrapper<>();

  // 常用条件构造
  wrapper.eq("name", "张三");            // name = '张三'
  wrapper.ne("age", 18);                // age != 18
  wrapper.gt("age", 20);                // age > 20
  wrapper.ge("age", 20);                // age >= 20
  wrapper.lt("age", 30);                // age < 30
  wrapper.le("age", 30);                // age <= 30
  wrapper.between("age", 20, 30);       // age BETWEEN 20 AND 30
  wrapper.like("name", "张");           // name LIKE '%张%'
  wrapper.orderByDesc("age");          // ORDER BY age DESC
  wrapper.select("id", "name");         // 只查询部分字段

  // 多条件拼接
  wrapper.eq("status", 1).like("name", "李");

  // 嵌套 or
  wrapper.eq("sex", "男").or().eq("sex", "女");

  // 子查询
  wrapper.inSql("id", "select id from user where age < 25");

  //and
  wraaper.and(qw -> {
  qw.like("name",serachText).or().like("introduction",serachText)})

  //排序 1.是否排序（boolean） 2.ture是升序，flase降序 3.排序字段
  queryWrapper.orderBy(StrUtil.isNotEmpty(sortField), sortOrder.equals("ascend"), sortField);  


  //修改
  wrapper.eq("name", "张三")
         .set("age", 30)       // 设置 age = 30
         .set("email", "new@example.com");
  userService.update(null, wrapper);  // 执行更新

  ```
* Lambda

  ```
  //LambdaQueryWrapper
  LambdaQueryWrapper<User> wrapper = new LambdaQueryWrapper<>();
  wrapper.eq(User::getName, "张三").lt(User::getAge, 30);
  List<User> list = userService.list(wrapper);
  //等价于：SELECT * FROM user WHERE name = '张三' AND age < 30;

  //LambdaUpdateWrapper
  LambdaUpdateWrapper<User> wrapper = new LambdaUpdateWrapper<>();
  wrapper.eq(User::getId, 1).set(User::getAge, 26);
  userService.update(null, wrapper);
  //等价于：UPDATE user SET age = 26 WHERE id = 1;

  //查询是否当前id是否存在数据，若不存在则报错
  boolean exist = this.lambdaQuery().eq(Picture::getId, pictureId).exists();
  ThrowUtils.throwIf(exist, ErrorCode.NOT_FOUND_ERROR, "请求更新的图片不存在");
  ```

##### 3.分页查询

分页查询的实现：

common.PageRequest包定义了基本分页查询的参数，在model.dto.user中定义UserQueryRequest类继承PageRequest，并且定义所需的元素。

```
    @PostMapping("/list/page/vo")
    @AuthCheck(mustRole = UserConstant.ADMIN_ROLE)
    public BaseResponse<Page<UserVO>> listUserVOByPage(@RequestBody UserQueryRequest userQueryRequest) {
        ThrowUtils.throwIf(userQueryRequest == null, ErrorCode.PARAMS_ERROR);
        //1.获取页面大小和当前页号信息：current，pageSize
        Long current = userQueryRequest.getCurrent();
        Long pageSize = userQueryRequest.getPageSize();
        //2.service.page(page,wrapper查询条件)，获得页面内容：userPage
        Page<User> userPage = userService.page(new Page<>(current, pageSize), userService.getQueryWrapper(userQueryRequest));
        //3.将Page<User>转为 Page<UserVO>格式封装为List<UserVO>：userVOList
        List<UserVO> userVOList = userService.getUserVOList(userPage.getRecords());
        //4.获取总页数等信息和页面信息封装为Page<UserVO>格式：userVOPage
        Page<UserVO> userVOPage = new Page<>(current, pageSize, userPage.getTotal());
        userVOPage.setRecords(userVOList);
        //5.返回userVOPage
        return ResultUtils.success(userVOPage);
    }
```

#### 2.权限管理功能

##### 1.权限枚举类：

com.moonbird.picturebackend.model.enums.UserRoleEnum

定义：

USER("用户", "user"),
ADMIN("管理员", "admin");

比如通过注解中的Constant:ADMIN_ROLE表示admin

`UserRoleEnum userRoleEnum = UserRoleEnum.getEnumByValue(loginUser.getUserRole());`

在定义的USER和ADMIN中寻找value等于admin的，显然是ADMIN

##### 2.权限管理：

com.moonbird.picturebackend.annotation.AuthCheck：定义注解@AuthCheck

com.moonbird.picturebackend.aop.AuthInterceptor：定义捕获携带注解的方法，并在执行前后定义执行逻辑

* @AuthCheck:表示为登录用户可用，此时默认传递信息为null
* @AuthCheck(mustRole = UserConstant.ADMIN_ROLE)：表示只有管理员可用

```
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

        //2.获取当前的用户信息获得权限：userRoleEnum（验证该用户是否进行登录，如果未登录则禁止访问该方法）
        RequestAttributes requestAttributes = RequestContextHolder.currentRequestAttributes();
        HttpServletRequest request = ((ServletRequestAttributes) requestAttributes).getRequest();
        User loginUser = userService.getLoginUser(request);
        UserRoleEnum userRoleEnum = UserRoleEnum.getEnumByValue(loginUser.getUserRole());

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
```

其中值得一提的地方在于：

* 如何获得注解提供的信息
* 如何获得登录信息

#### 3.登录功能流程

![image.png](image.png)

* 更新Session，将user保存在Session

  ```
          //5.记录用户的登录态 ***
          request.getSession().setAttribute(USER_LOGIN_STATE, user);
          return this.getLoginUserVO(user);
  ```
*
* 登录后通过Session获取保存的user信息：

  ```
      @Override
      public User getLoginUser(HttpServletRequest request) {
          //1.判断是否已经登录
          User currentUser = (User) request.getSession().getAttribute(USER_LOGIN_STATE);
          if (currentUser == null || currentUser.getId() == null) {
              throw new BusinessException(ErrorCode.NOT_LOGIN_ERROR);
          }
          //2.从数据库中查询
          long userId = currentUser.getId();
          currentUser = this.baseMapper.selectById(userId);
          if (currentUser == null) {
              throw new BusinessException(ErrorCode.NOT_LOGIN_ERROR);
          }
          return currentUser;
      }
  ```

## 0528:

### 内容：图片上传模块设计

#### 1.通用文件的上传与下载：

![image.png](image.png)

##### 配置文件

* 定义config文件：配置环境信息 CosClientConfig
* application-local环境中配置：

  ```
  # 对象存储配置（需要从腾讯云获取）  
  cos:  
    client:  
      host: xxx  
      secretId: xxx  
      secretKey: xxx  
      region: xxx  
      bucket: xxx

  ```

##### 封装接口：

* CosManager：
  将定义好的地址和文件上传给客户端，并且设置获取图片基本信息
* FileManager ：uploadPicture（相当于中转，不负责上传）

  ```
       * 上传图片
       * 传入在服务器下载的文件夹地址与文件
       * 1.上传图片 2.返回图片信息
       * 主要流程：
       * 1.将传入的文件夹地址和自定义的地址进行拼接为新路径地址：/public/日期 + uuid + 文件名称
       * 2.在本机创建空文件，并将传入文件与之替换，随后调用cosManager的上传图片功能，将图片上传并获得返回图片信息
       * 3.将图片信息进行基本封装（后续还需要在Service层进行进一步封装，因为这里只是写的通用代码）
  ```

#### 2.图片管理接口开发

##### 测试接口：

FileController 测试上传和下载功能是否正常

##### 所有接口设计：

Controller层：

* 上传图片
* 删除图片
* 更新图片（管理员）
* 编辑图片
* 根据id获取图片（管理员）
* 根据id获取图片封装类
* 分页获取图片列表（管理员）
* 分页获取图片列表封装类

Service层：

* 上传图片功能
* pictureQueryRequest

## 6.27：

### HTML文件格式

应用场景：从HMTL文件中截取文件URL，通过URL进行批量上传图片信息

#### HTML文件操作举例：

```
<!DOCTYPE html>
<html>
<head>
    <title>Bing 图片搜索 - 猫</title>
</head>
<body>
    <!-- 包含图片的 div 容器 -->
    <div class="dgControl">
        <img class="mimg" src="https://example.com/cat1.jpg?width=200" alt="猫1">
        <img class="mimg" src="https://example.com/cat2.jpg?width=200" alt="猫2">
        <img class="mimg" src="" alt="空图片">  <!-- src 为空，会被跳过 -->
        <img class="mimg" src="https://example.com/cat3.jpg?width=200" alt="猫3">
    </div>
</body>
</html>
```

1. 获取 HTML 文档:

从https://cn.bing.com/images/async?q=猫中获取HTML文件document

```
   String fetchUrl = "https://cn.bing.com/images/async?q=猫";
   Document document = Jsoup.connect(fetchUrl).get();
```

2. 查找 class="dgControl" 的 div

查找 HTML 中 第一个 class="dgControl" 的 <div> 元素

```
Element div = document.getElementsByClass("dgControl").first();
得到如下：
<div class="dgControl">
    <img class="mimg" src="https://example.com/cat1.jpg?width=200" alt="猫1">
    <img class="mimg" src="https://example.com/cat2.jpg?width=200" alt="猫2">
    <img class="mimg" src="" alt="空图片">
    <img class="mimg" src="https://example.com/cat3.jpg?width=200" alt="猫3">
</div>
```

3. 选择 div 下的所有 class="mimg" 的图片

```
Elements imgElementList = div.select("img.mimg");
得到如下：
<img class="mimg" src="https://example.com/cat1.jpg?width=200" alt="猫1">
<img class="mimg" src="https://example.com/cat2.jpg?width=200" alt="猫2">
<img class="mimg" src="" alt="空图片">
<img class="mimg" src="https://example.com/cat3.jpg?width=200" alt="猫3">
```

4. 遍历图片并提取 src

```
for (Element imgElement : imgElementList) {
    String fileUrl = imgElement.attr("src");
    if (StrUtil.isBlank(fileUrl)) {
        log.info("当前链接为空，已跳过: {}", fileUrl);
        continue;
    }
    // 处理 URL（去掉 ? 后的参数）
    int questionMarkIndex = fileUrl.indexOf("?");
    if (questionMarkIndex > -1) {
        fileUrl = fileUrl.substring(0, questionMarkIndex);
    }
    log.info("提取的图片地址: {}", fileUrl);
}
```

执行过程：

第一张图片：

src="https://example.com/cat1.jpg?width=200"

处理后：https://example.com/cat1.jpg

输出：提取的图片地址: https://example.com/cat1.jpg

第二张图片：

src="https://example.com/cat2.jpg?width=200"

处理后：https://example.com/cat2.jpg

输出：提取的图片地址: https://example.com/cat2.jpg

第三张图片：

src=""（为空）

输出：当前链接为空，已跳过:

第四张图片：

src="https://example.com/cat3.jpg?width=200"

处理后：https://example.com/cat3.jpg

输出：提取的图片地址: https://example.com/cat3.jpg

5. 最终输出结果

假设 count=2（最多上传 2 张图），代码的最终行为：

成功上传 cat1.jpg 和 cat2.jpg。

跳过空 src 的图片。

因为 count=2，不会处理 cat3.jpg。

方法返回 uploadCount=2。

### Jsoup相关接口：

1. 获取HTML文档、
    1. 从URL中进行加载文档：
   ```
   Document doc = Jsoup.connect("https://example.com")
    .timeout(5000)       // 设置超时（毫秒）
    .userAgent("Mozilla") // 设置 User-Agent
    .get();              // 发送 GET 请求
   ```
    2. 从字符串\文件中加载文档；
   ```
       // 从字符串解析
    
    String html = "<html><body>Hello</body></html>";
    Document doc = Jsoup.parse(html);
    
    // 从文件解析
    File file = new File("page.html");
    Document doc = Jsoup.parse(file, "UTF-8");

   ```

2. 查找元素
    1. 按选择器查找
    ```
   Elements links = doc.select("a");          // 所有 <a> 标签
    Elements titles = doc.select(".title"); // class="title" 的元素
    Elements ids = doc.select("#header"); // id="header" 的元素
   ```  
    2. 按属性查找
     ```
   Elements links = doc.select("a"); // 所有 <a> 标签
   Elements titles = doc.select(".title"); // class="title" 的元素
   Elements ids = doc.select("#header"); // id="header" 的元素
   ```  
    3. 按类名或标签名查找
    ```
    Elements divs = doc.getElementsByClass("content"); // class="content" 的元素
    Elements ps = doc.getElementsByTag("p");           // 所有 <p> 标签
    ```  
    4. 获取单个元素
     ```
    Element firstLink = doc.select("a").first(); // 第一个 <a> 标签
    Element lastDiv = doc.select("div").last();  // 最后一个 <div>
    Element byId = doc.getElementById("main");   // 通过 id 获取
    ```  
3. 提取数据
    1. 获取元素属性
     ```
    String src = img.attr("src");       // 获取属性值
    String className = div.attr("class");
    String absUrl = link.attr("abs:href"); // 获取绝对 URL（需 baseUri）
    ```     
    2. 获取元素文本/HTML
    ```
   String src = img.attr("src");       // 获取属性值
   String className = div.attr("class");
   String absUrl = link.attr("abs:href"); // 获取绝对 URL（需 baseUri）
    ```     
    3. 遍历元素
    ```
    for (Element link : links) {
    System.out.println(link.attr("href"));
    }
    ```     
4. 修改HTML文档
    1. 设置属性/文本
    ```
    img.attr("src", "new-image.jpg");  // 修改属性
    div.text("New Text");              // 修改文本（会转义 HTML）
    div.html("<b>New HTML</b>");       // 修改内部 HTML
    ```     
    2. 添加/删除元素
    ```
    div.append("<p>New Paragraph</p>"); // 在末尾添加
    div.prepend("<p>First</p>");       // 在开头添加
    element.remove();                   // 删除元素
    ```     
5. 处理相对路径
   ```
    Document doc = Jsoup.connect("https://example.com").get();
    Element link = doc.select("a").first();
    String absUrl = link.attr("abs:href"); // 输出绝对 URL（如 https://example.com/page）
    ```     

## BUG合集:

### 1.关闭服务时端口未进行关闭

会导致每次重新开启服务时，会报错服务端口被占用，需要调用命令行查询该端口，并进行taskkill

解决：

在设置中将maven中的选项：将 IDE 构建/运行操作委托给 Maven 关闭，如图所示。

![image_1.png](resource_imges/image_1.png)

### 2.后端返回数据精度丢失

现象：

在前后端交互中，后端返回的 `id` 是一个较长的 `Long` 类型整数，在文档工具（如 Swagger）中显示正常，但在前端页面（通常是浏览器）中查看数据时，
`id` 的**后两位会变为 0**，即出现精度丢失的现象。

原因：

这是因为 JavaScript 的 `Number` 类型（即 IEEE 754 双精度浮点数）最大安全整数为 `2^53 - 1`（即9007199254740991）。当后端返回的
Long 类型 ID 超过这个值时，JavaScript 无法准确表示这些大整数，导致显示的 `id` 尾数发生截断或变形，进而影响数据的准确性和唯一性。

解决：com.moonbird.picturebackend.config.JsonConfig

在后端将 `Long` 类型数据在序列化成 JSON 时转换为字符串类型。这可以通过 Jackson 提供的 `ToStringSerializer` 实现。通过配置
`ObjectMapper` 来实现全局的 Long 类型转 String。

### 3.Long和long的区分

在文件上传功能的开发中，PictureUploadRequest的类下用long定义Id字段:此时在controller层中接收的id默认为0，影响后续代码判断（因为没有传数值，所以本应该是Null）。

解决：使用Long类型对id进行定义
包装类Long和基本类long的区别：

| 特性           | `long`（基本类型）          | `Long`（包装类型）            |
|--------------|-----------------------|-------------------------|
| 是否可以为 `null` | ❌ 不能为 `null`，默认值是 `0` | ✅ 可以为 `null`            |
| 默认值          | `0`                   | `null`                  |
| 是否为对象        | ❌ 不是对象                | ✅ 是对象（`java.lang.Long`） |
| 是否支持泛型       | ❌ 不支持（Java 泛型只支持对象）   | ✅ 支持（如 `List<Long>`）    |
| 自动装箱/拆箱      | 不支持，需手动转为对象           | 自动支持（`long ↔ Long`）     |

### 4.

### 5.待续
