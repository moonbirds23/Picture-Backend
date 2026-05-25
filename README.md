# 智能协同云图库 (Smart Collaborative Cloud Gallery)

> 一个基于 Spring Boot 的在线图片管理与多人实时协作平台，支持图片上传、管理、AI 扩图、以图搜图、团队空间协作等功能。

## 项目简介

智能协同云图库是一个功能完整的图片管理后端服务，提供了从用户注册登录、图片上传管理、到团队空间协作、实时编辑的全链路能力。项目采用主流 Java 技术栈构建，架构清晰、易于扩展。

### 核心功能

#### 用户模块
- 用户注册 / 登录 / 登出（Session 基于 Redis 分布式存储）
- 管理员对用户的 CRUD 管理
- 基于 Sa-Token 的双重权限体系（用户角色 + 空间角色）

#### 图片模块
- 本地上传 & URL 远程抓取上传（模板方法模式）
- 图片存储对接腾讯云 COS（自动压缩、生成缩略图）
- 图片 CRUD、批量编辑、审核流程
- 按颜色搜索图片（基于颜色相似度算法）
- 以图搜图（搜索引擎结果爬取）
- 批量抓取 Bing 图片上传

#### AI 能力
- **AI 扩图（Outpainting）**：集成阿里云 DashScope API，实现图像外推扩展
- 支持异步任务创建与结果查询

#### 空间模块
- 私有空间 & 团队空间
- 空间级别体系（普通版 / 专业版 / 旗舰版），限制容量和数量
- 空间成员管理（viewer / editor / admin 三级角色）
- 细粒度权限控制（查看 / 上传 / 编辑 / 删除 / 成员管理）

#### 空间分析
- 空间使用率分析
- 图片分类 / 标签分布分析
- 图片大小分段分析
- 用户上传行为分析
- 空间排行

#### 实时协作
- 基于 WebSocket 的图片实时编辑
- 多人同时在线编辑同一图片
- 编辑操作实时广播同步

## 技术栈

| 技术 | 版本 | 用途 |
|------|------|------|
| Java | 1.8 | 编程语言 |
| Spring Boot | 2.6.13 | 应用框架 |
| MyBatis-Plus | 3.5.12 | ORM 框架 |
| MySQL | 8.x | 关系数据库 |
| Redis | 7.x | 缓存 & 分布式 Session |
| Spring Session | - | 分布式会话管理 |
| Sa-Token | 1.39.0 | 权限认证框架 |
| 腾讯云 COS | 5.6.227 | 对象存储 |
| WebSocket | - | 实时通信 |
| Knife4j | 4.4.0 | API 文档 |
| Hutool | 5.8.38 | Java 工具库 |
| Caffeine | 3.1.8 | 本地缓存 |
| Jsoup | 1.15.3 | HTML 解析 |
| Lombok | - | 代码简化 |
| Spring AOP | - | 切面编程 |

## 项目架构

```
┌─────────────────────────────────────────────────────┐
│                   Controller 层                       │
│  UserController  PictureController  SpaceController  │
│  SpaceUserController  SpaceAnalyzeController         │
│  FileController  MainController                      │
├─────────────────────────────────────────────────────┤
│                    Service 层                         │
│  UserService  PictureService  SpaceService           │
│  SpaceUserService  SpaceAnalyzeService               │
├─────────────────────────────────────────────────────┤
│                    Manager 层                         │
│  CosManager  SpaceUserAuthManager                    │
│  PictureUploadTemplate (模板方法模式)                  │
│  aliYunAiApi  ImageSearchApiFacade (门面模式)         │
│  PictureEditHandler (WebSocket)                      │
├─────────────────────────────────────────────────────┤
│                    Mapper 层                          │
│  UserMapper  PictureMapper                           │
│  SpaceMapper  SpaceUserMapper                        │
├─────────────────────────────────────────────────────┤
│                  Infrastructure                       │
│  MySQL  Redis  COS  WebSocket  AliYun AI             │
└─────────────────────────────────────────────────────┘
```

### 设计模式应用

| 模式 | 应用场景 |
|------|---------|
| **模板方法** | `PictureUploadTemplate` 定义上传流程，子类实现差异化逻辑 |
| **门面模式** | `ImageSearchApiFacade` 封装以图搜图复杂调用链 |
| **AOP 切面** | `@AuthCheck` 注解实现方法级权限拦截 |
| **观察者模式** | WebSocket 广播编辑操作给所有协作者 |

## 快速开始

### 环境要求

- JDK 1.8+
- Maven 3.6+
- MySQL 8.0+
- Redis 7.0+

### 1. 克隆项目

```bash
git clone https://github.com/moonbirds23/Picture-Backend.git
cd Picture-Backend
```

### 2. 启动中间件

使用 Docker Compose 一键启动 MySQL 和 Redis：

```bash
docker-compose up -d
```

或手动启动本地服务。

### 3. 初始化数据库

执行 `sql/create_table.sql` 脚本创建表结构。

### 4. 配置环境变量

需要配置以下环境变量（或使用 `application-local.yml`）：

| 变量名 | 说明 |
|--------|------|
| `COS_SECRET_ID` | 腾讯云 COS SecretId |
| `COS_SECRET_KEY` | 腾讯云 COS SecretKey |
| `COS_REGION` | COS 存储桶地域 |
| `COS_BUCKET` | COS 存储桶名称 |
| `COS_HOST` | COS 访问域名 |
| `ALIYUN_AI_API_KEY` | 阿里云 DashScope API Key |

### 5. 启动应用

```bash
mvn spring-boot:run
```

服务启动后访问：
- **API 服务**：http://localhost:8123/api
- **接口文档**：http://localhost:8123/api/doc.html
- **健康检查**：http://localhost:8123/api/health

## API 文档

项目集成 Knife4j，启动后访问 `/api/doc.html` 即可查看全部接口文档。

### 主要接口模块

| 模块 | 路径前缀 | 说明 |
|------|---------|------|
| 用户 | `/api/user` | 注册、登录、用户管理 |
| 图片 | `/api/picture` | 上传、编辑、搜图、AI 扩图 |
| 空间 | `/api/space` | 空间 CRUD |
| 空间成员 | `/api/spaceUser` | 成员管理 |
| 空间分析 | `/api/space/analyze` | 多维度统计分析 |
| 文件测试 | `/api/file` | 上传下载测试 |
| WebSocket | `/api/ws/picture/edit` | 实时协作编辑 |

## 数据库表结构

| 表名 | 说明 |
|------|------|
| `user` | 用户表 |
| `picture` | 图片表（含审核状态、空间关联、颜色信息） |
| `space` | 空间表（含级别、容量限制） |
| `space_user` | 空间用户关联表（含角色） |

## 开发计划

- [ ] 引入 Spring AI / LangChain4j 统一 AI 调用抽象
- [ ] 向量数据库集成（Milvus / PgVector），实现语义搜索
- [ ] 图片描述自动生成（RAG 流水线）
- [ ] CI/CD 自动化构建与部署
- [ ] 单元测试与集成测试覆盖
- [ ] 前端管理面板

## License

MIT License
