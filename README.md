<div align="center">

<img src="icon-512.png" width="120" alt="OrbiTunnel logo" />

# OrbiTunnel

**নিজের সার্ভার, নিজের টানেল — SSH Tunnel Client for Android**

[![Platform](https://img.shields.io/badge/platform-Android-00E5C7)](#)
[![Kotlin](https://img.shields.io/badge/Kotlin-1.9-9B6BFF)](#)
[![License](https://img.shields.io/badge/license-MIT-blue)](#license)

### 📥 Download

**[⬇️ OrbiTunnel v1.0.0 APK](https://github.com/NayonCodeX/orbitunnel/releases/download/v1.0.0/orbitunnel-v1.0.0.apk)**

</div>

---

## ✨ ফিচার

- 🌐 **SSH টানেল (আসল)** — নিজের SSH সার্ভারে এনক্রিপ্টেড কানেকশন, ফোনে লোকাল **SOCKS5 প্রক্সি** (127.0.0.1)
- 🛰️ **প্রোটোকল ফিল্ড** — SSH / Trojan / VMess / VLESS / Shadowsocks কনফিগ সেভ, এডিট, ইমপোর্ট/এক্সপোর্ট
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

## ⚠️ সৎ সীমাবদ্ধতা (v1.0.0)

- **SSH** প্রোটোকলেই আসল টানেল চলে (SOCKS5 প্রক্সি হিসেবে)। প্রক্সি সাপোর্ট করে এমন অ্যাপে `127.0.0.1:1080` বসালে ট্রাফিক SSH সার্ভার দিয়ে যাবে।
- **Trojan / VMess / VLESS / Shadowsocks / SlowDNS / Payload** — ফিল্ড ও কনফিগ পুরোপুরি সেভ/ইমপোর্ট/এক্সপোর্ট হয়, কিন্তু নেটিভ কোর (sing-box/Xray) এখনো যুক্ত হয়নি, তাই ওই প্রোটোকলে কানেক্ট হবে না। অ্যাপ ভুয়া "কানেক্টেড" দেখায় না।
- পুরো ফোনের সব ট্রাফিক ঘোরাতে (system-wide TUN VPN) নেটিভ কোর লাগবে — VpnService অনুমতির ফ্লো তৈরি আছে, কোর যোগ হলেই চালু হবে।

## 🛠️ বিল্ড

GitHub Actions দিয়ে টেস্ট + লিন্ট + APK বিল্ড হয় (`.github/workflows/build.yml`)।
লোকালে: Android Studio / Gradle 8.7, JDK 17, compileSdk 34, minSdk 26।

## 👤 Credit

**Made by Nayon Ahamed (NayonCodeX)**

- GitHub: https://github.com/NayonCodeX
- Facebook: https://www.facebook.com/NayonAhamedOfficial

## 📄 License

MIT — [LICENSE](LICENSE)

SSH কোর: [mwiede/jsch](https://github.com/mwiede/jsch) (BSD-3-Clause)
