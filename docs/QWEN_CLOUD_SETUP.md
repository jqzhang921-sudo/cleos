# Cleos 千问云配置

在千问云控制台创建 API Key，然后在 Cleos 选择同地域的「千问 · 新加坡」或「千问 · 北京」。聊天、转写和配音如果填写完全相同的接口地址，Cleos 可以共用已保存的 Key。各模型的可用性和费用以账号与地域为准。[千问云 API Key 文档](https://docs.qwencloud.com/api-reference/preparation/api-key)

| 地域 | 接口地址 |
| --- | --- |
| 新加坡 | `https://ap-southeast-1.maas.qwencloudapi.com/compatible-mode/v1` |
| 中国北部 2（北京） | `https://cn-beijing.maas.qwencloudapi.com/compatible-mode/v1` |

## 发语音给 TA

打开「设置 → 发语音」，选地域，填 Key 并保存，然后点「试一下」。测试会上传一秒静音。连接成功后，在私聊或群聊里长按麦克风说一句话，即可验证真实语音能否转成文字。

| 可选模型 | 用途 |
| --- | --- |
| `qwen3-asr-flash` | 默认的多语种语音转写 |
| `qwen-audio-3.1-asr-flash` | Qwen Audio 3.1 的录音转写 |
| `qwen-audio-3.0-asr-flash` | Qwen Audio 3.0 的录音转写 |

Cleos 会根据模型调用千问的聊天兼容接口或语音识别接口。以上三个选项都会把录音转成原文。普通语音通话和群聊通话在使用「发语音」的转写设置时也可用这些模型。开启原生多模态的私聊可直接把录音交给主模型处理。[Qwen3 ASR](https://docs.qwencloud.com/api-reference/speech-recognition/qwen-asr/api-reference) · [Qwen Audio ASR](https://docs.qwencloud.com/api-reference/speech-recognition/qwen-audio-asr/http-api)

## 给 TA 配音

打开「设置 → TA 的声音」，点「其他接口」，选千问地域，再选合成模型。预设会填入一个默认音色，也可以手动填写该模型和地域支持的音色 ID。用这一页的「试听」确认。想让 TA 主动发语音条，再在「能做的事」里打开「发语音条」。

| 可选模型 | 默认音色 ID |
| --- | --- |
| `qwen3-tts-flash` | `Cherry` |
| `qwen-audio-3.1-tts-flash` | `longanhuan_v3.1` |
| `qwen-audio-3.1-tts-plus` | `longanhuan_v3.1` |

这个设置供 TA 的语音条、朗读和使用独立配音服务的通话使用。原生实时通话的声音由实时模型生成。[Qwen3 TTS](https://docs.qwencloud.com/api-reference/speech-synthesis/qwen-tts) · [Qwen Audio TTS](https://docs.qwencloud.com/api-reference/speech-synthesis/qwen-audio-tts/http-api) · [Qwen Audio 音色表](https://docs.qwencloud.com/developer-guides/speech/voice-list/qwen-audio-tts)

## 聊天、图片、视频和实时通话

在 TA 的模型设置里选择千问地域，保存聊天配置。预设为 `qwen3.8-omni-flash`。如果主要打字，也可以从模型列表选账号支持的聊天模型，例如 `qwen3.8-flash`，具体输入能力以千问模型说明为准。[千问文本与视觉模型](https://docs.qwencloud.com/developer-guides/getting-started/text-generation-models)

选 `qwen3.8-omni-flash` 后，可在 TA 的模型页打开「优先用原生多模态」。私聊把文字、图片、录音和 MP4 视频交给同一个聊天模型，聊天模型返回文字。支持的千问地址在单人通话时会使用 `qwen3.8-omni-flash-realtime`，通过 WebSocket 接收语音回复。请用设置里的原生连接测试确认账户已开通实时模型。[Qwen Omni](https://docs.qwencloud.com/developer-guides/speech/multimodal-speech) · [Qwen Omni Realtime](https://docs.qwencloud.com/developer-guides/speech/realtime-multimodal-speech)

## 实时同传

`qwen3.8-livetranslate-flash-realtime` 用于一边说、一边翻译成另一种语言。Cleos 当前没有实时同传入口。日常语音条请在「发语音」选择上面的 ASR 模型。[Qwen LiveTranslate](https://docs.qwencloud.com/api-reference/speech-translation/livetranslate-realtime/websocket-access)
