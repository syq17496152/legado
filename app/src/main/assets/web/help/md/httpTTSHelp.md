# 在线朗读规则说明

> 适用版本：阅读M 3.26（2026-11-26 版）
> 最后核对日期：2026-11-26

在线朗读规则（HTTP 朗读引擎）用一段 URL 模板向在线语音接口取音频，再由阅读播放。登录、请求头、Cookie 等能力与书源一致。

## 编辑器字段

* 名称：朗读引擎在列表中的名字。
* 发言人列表 JSON：可选。形如 `[{"speakerName":"晓晓","toneID":"xxx"}]`，也支持 `[{"groupName":"女声","items":[...]}]` 分组；为空时该引擎作为一个普通发言人使用。
* 情绪列表 JSON：可选。字段使用 `emotionName` / `emotionTag`，填写后角色和快捷选择里可以选默认情绪。
* url：朗读地址规则，写法与书源 URL 规则相同；支持 `method`、`headers`、`body` 等参数。
* Content-Type：请求头里的内容类型，按接口要求填写，一般留空或填 `audio/mpeg`。
* 并发率：限制同时请求的数量，格式同书源并发率。
* 生成线程数：预生成音频时的线程数。
* 登录 URL / 登录 UI / 登录检测 JS：接口需要登录时使用，写法同书源。
* Header、jsLib：自定义请求头和共享 JS。

## 可用变量

```js
speakText  // 要朗读的文本
speakSpeed // 朗读速度，整数，越大越快（具体范围由接口决定）
```

示例：

```
http://tts.example.com/text2audio,{
    "method": "POST",
    "body": "tex={{java.encodeURI(java.encodeURI(speakText))}}&spd={{String((speakSpeed + 5) / 10 + 4)}}&per=5003&idx=1&lan=zh&vol=5&pit=5&_res_tag_=audio"
}
```

## 使用提示

* 朗读速度来自阅读页的语速设置，规则里按接口要求换算成自己的参数即可。
* 接口返回的必须是音频流；返回网页或 JSON 时播放会失败，可用「日志」查看请求结果。
* 编辑器顶部提供「登录 / 复制 / 粘贴 / 登录头 / 清登录头 / 日志 / 帮助」快捷操作，调规则时先用「日志」确认请求和返回是否正常。
