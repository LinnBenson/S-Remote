# S Remote 架构

## 页面与配置

MainActivity 监听折叠姿态和前后台切换。SRemote 按当前页面组合电脑列表、编辑表单、连接弹窗或远程桌面。ComputerState 保存页面状态，退出编辑时清空密码草稿。ComputerStore 保存电脑配置，PasswordStore 使用 Android Keystore 保护用户选择保存的密码。

## 连接与画面

RdpSession 随 Activity 的 ViewModel 存活，通过 LibFreeRDP 管理原生连接。ConnectionPreparation 在工作线程加载原生库并准备参数，主线程只接管仍有效的句柄。默认网络切换时，NetworkRecovery 等待原生重连结束后才决定是否补连一次。请求动态分辨率后，继续按服务端实际返回的画面尺寸绘制。自动分辨率或启用自适应铺满时，等待布局稳定后再请求新尺寸。固定轴取自电脑配置或首次连接的视口，另一轴按当前视口比例计算。收到新画面前按比例完整显示，避免裁切。

原生回调将变化区域写入帧缓冲。实时模式合并相邻绘制之间的更新通知，限帧模式由 FrameScheduler 合并刷新请求，DesktopPresentation 在到期时复制变化区域。写入、复制和绘制共用帧锁。切换会话或尺寸时清除旧的刷新任务和缓存。光标移动可以单独触发绘制，不会提前显示下一帧。

## 输入

DesktopView 处理桌面触摸、鼠标和系统输入法。RemoteDeck 将自绘键盘的多指触摸交给 DeckInput 判定，避免组合键与拖动、滚动互相干扰。会话重连后通过输入代次隔离旧按键。KeyboardDivider 在拖动时调整本地布局，结束后按电脑、窗口短边是否达到 600 dp 和横竖屏分别保存键盘高度。
