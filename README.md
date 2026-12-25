<div align="center">

<img src="icon-512.png" width="120" alt="OrbiTunnel logo" />

# OrbiTunnel

**নিজের সার্ভার, নিজের টানেল — SSH + Xray Tunnel Client for Android**

[![Platform](https://img.shields.io/badge/platform-Android-00E5C7)](#)
[![Kotlin](https://img.shields.io/badge/Kotlin-1.9-9B6BFF)](#)
[![License](https://img.shields.io/badge/license-MIT-blue)](#license)

### 📥 Download

**[⬇️ OrbiTunnel v1.1.0 APK](https://github.com/NayonCodeX/orbitunnel/releases/download/v1.1.0/orbitunnel-v1.1.0.apk)**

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
- 🎨 **ডার্ক প্রিমিয়াম ডিজাইন** — deep navy, teal/violet glow, orbit-ring কানেক্ট বাটন

## ⚠️ সৎ সীমাবদ্ধতা (v1.1.0)

- **SSH / Trojan / VMess / VLESS / Shadowsocks** — সবই আসল কোরে কানেক্ট হয়, TUN দিয়ে পুরো ফোনের ট্রাফিক যায়।
- **SlowDNS / Payload / Inject / UDPGW** — ফিল্ড সেভ/ইমপোর্ট/এক্সপোর্ট হয়, কিন্তু ওই মোডে কানেক্ট এখনো হয় না।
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
