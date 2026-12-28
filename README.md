<div align="center">

<img src="icon-512.png" width="120" alt="OrbiTunnel logo" />

# OrbiTunnel

**নিজের সার্ভার, নিজের টানেল — SSH + Xray Tunnel Client for Android**

[![Platform](https://img.shields.io/badge/platform-Android-00E5C7)](#)
[![Kotlin](https://img.shields.io/badge/Kotlin-1.9-9B6BFF)](#)
[![License](https://img.shields.io/badge/license-MIT-blue)](#license)

### 📥 Download

**[⬇️ OrbiTunnel v1.2.0 APK](https://github.com/NayonCodeX/orbitunnel/releases/download/v1.2.0/orbitunnel-v1.2.0.apk)**

</div>

---

## ✨ ফিচার

- 🌐 **SSH টানেল (আসল)** — নিজের SSH সার্ভারে এনক্রিপ্টেড কানেকশন
- 🚀 **নেটিভ Xray কোর (v1.1.0)** — **Trojan / VMess / VLESS / Shadowsocks আসলেই কানেক্ট হয়** (ws / grpc / xhttp / tcp, TLS / REALITY)
- 🛣️ **TUN পুরো ফোন রাউটিং** — hev-socks5-tunnel দিয়ে সব অ্যাপের ট্রাফিক টানেলে
- 🔗 **শেয়ার লিংক ইমপোর্ট** — `trojan://` `vless://` `vmess://` `ss://` পেস্ট করলেই সার্ভার যোগ
- 🐌 **SlowDNS ফিল্ড** — NS ও DNS সার্ভার
- 💉 **Payload / Inject ফিল্ড** — payload template, proxy host/port, inject method
- 📡 **UDPGW পোর্ট** ও **Custom DNS**
- 📅 **মেয়াদের তারিখ** — কত দিন বাকি দেখায়, মেয়াদ শেষ হলে কানেক্ট আটকায়
- 🔒 **কনফিগ লক** — পাসওয়ার্ড দিয়ে কনফিগ লক; AES-256 লক এক্সপোর্ট (পাসওয়ার্ড ছাড়া খুলবে না)
- 📤 **ইমপোর্ট / এক্সপোর্ট / শেয়ার** — JSON ফাইল, পেস্ট, শেয়ার শিট (পাসওয়ার্ডসহ/ছাড়া)
- 🔄 **Auto-Reconnect** — সংযোগ ছিন্ন হলে আবার চেষ্টা
- 📊 **স্পিড মিটার, সেশন টাইমার, ডেটা হিসাব** — আসল ট্রাফিক থেকে
- 📜 **লগ স্ক্রিন** — কপি/শেয়ারসহ
- 🔔 **নোটিফিকেশন** — সেখান থেকেই ডিসকানেক্ট
- 🔐 **পাসওয়ার্ড সুরক্ষা** — Android KeyStore AES-GCM এনক্রিপশনে সেভ, হোস্ট-কী পিনিং (TOFU)
- ⬆️ **Auto-Update** — নতুন ভার্সন এলে অ্যাপের ভিতরেই আপডেট
- 🎨 **প্রিমিয়াম ডিজাইন (v1.2.0)** — বেগুনি/সায়ান, **ডার্ক + লাইট মোড**, orbit-ring কানেক্ট বাটন, অ্যানিমেটেড স্ট্যাটাস
- 🎛️ **প্রোটোকল সিলেক্টর ও ফিল্টার** — হোম থেকে প্রোটোকল বাছুন, সার্ভার লিস্ট ফিল্টার করুন
- ⭐ **ফেভারিট + ল্যাটেন্সি পিং** — আসল TCP পিং মেপে সাজানো হয় (ভুয়া সংখ্যা নয়)
- 🕘 **কানেকশন হিস্ট্রি** — শেষ কানেক্ট, কতবার, সাম্প্রতিক ফলাফল
- 🔐 **SSH ট্রান্সপোর্ট ইঞ্জিন** — Direct / **SSL-TLS** / **HTTP CONNECT** / **WebSocket** (নিজের অনুমোদিত সার্ভারে)
- 🧾 **Payload প্রিভিউ** — টেমপ্লেট যাচাই/প্রিভিউ (কনফিগ-শুধু, পাঠানো হয় না)
- 🩺 **ডায়াগনস্টিকস** — DNS/TCP/SSL/WebSocket/HTTP CONNECT/UDPGW/কোর আসল পরীক্ষা
- ⏱️ **টাইমআউট সেটিং, নেটওয়ার্ক বদলালে রিকানেক্ট, ব্যাকঅফ**

## ✅ Quality Gate (v1.2.0)

| পরীক্ষা | অবস্থা |
|---|---|
| Kotlin কম্পাইল (android.jar + JSch) | ✅ PASS |
| Unit test (validation/JSON/lock/Xray/payload/favorites/history) | ✅ 17/17 PASS |
| HTTP CONNECT + WebSocket ইঞ্জিন (লোকাল সার্ভার) | ❌ NOT TESTED — sandbox-এ loopback accept বন্ধ, ফোন/CI টেস্ট বাকি |
| CI test + lint + APK build | ⏳ পাবলিশের সময় |
| ফোনে ইনস্টল/ডিজাইন (Galaxy A10s, Android 10) | ❌ NOT TESTED — ফোন টেস্ট বাকি |
| আসল সার্ভারে SSH/Trojan/VLESS কানেক্ট | ❌ NOT TESTED — ফোন টেস্ট বাকি |
| SSL/WebSocket/HTTP CONNECT আসল সার্ভারে | ❌ NOT TESTED — ফোন টেস্ট বাকি |
| TUN পুরো ফোন রাউটিং | ❌ NOT TESTED — ফোন টেস্ট বাকি |

## ⚠️ সৎ সীমাবদ্ধতা (v1.2.0)

- **SSH / Trojan / VMess / VLESS / Shadowsocks** — সবই আসল কোরে কানেক্ট হয়, TUN দিয়ে পুরো ফোনের ট্রাফিক যায়।
- **SlowDNS** — শুধু কনফিগ ফিল্ড সেভ হয়, DNS টানেল কানেক্ট হয় না। **Payload** — শুধু যাচাই/প্রিভিউ, পাঠানো হয় না। **UDPGW** — গেটওয়ে পৌঁছানো যায় কিনা পরীক্ষা হয়; UDP ট্রাফিক TUN→SOCKS5 পথেই যায়।
- নেটিভ কোরের কারণে APK আগের চেয়ে বড় (~40 MB)। ফোনে আসল সার্ভারে কানেক্ট টেস্ট দরকার।

## 🛠️ বিল্ড

GitHub Actions দিয়ে টেস্ট + লিন্ট + APK বিল্ড হয়। নেটিভ কোর রিপোতে রাখা হয় না — CI-তে `scripts/fetch-core.sh` Xray `libv2ray.aar` (AndroidLibXrayLite v26.12.22) ডাউনলোড করে ও hev-socks5-tunnel NDK দিয়ে বিল্ড করে।
লোকালে: Android Studio / Gradle 8.7, JDK 17, compileSdk 34, minSdk 26।

## 👤 Credit

**Made by Nayon Ahamed (NayonCodeX)**

- GitHub: https://github.com/NayonCodeX
- Facebook: https://www.facebook.com/NayonAhamedOfficial

## 📄 License

MIT — [LICENSE](LICENSE)

SSH কোর: [mwiede/jsch](https://github.com/mwiede/jsch) (BSD-3-Clause) •
Xray কোর: [2dust/AndroidLibXrayLite](https://github.com/2dust/AndroidLibXrayLite) (LGPL-3.0) •
TUN: [heiher/hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel) (MIT)
