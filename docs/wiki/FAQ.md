# FAQ

**Is it really free?**
Yes. Redline is open source under the GPL-3.0 licence, with no ads, no paid features and no accounts. If it helps you, you can [support it on Ko-fi](https://ko-fi.com/lionblaze55).

**Does it collect any data?**
No. There's no analytics, no crash reporting service and no Redline server. Your logs and settings stay on your phone. The only network traffic is map tiles from OpenStreetMap when you view a drive's route, and uploads to a server *you* configure under Live upload.

**Will it work with my car?**
If your car has an OBD-II port (US cars from 1996, EU petrol from 2001, EU diesel from 2004, and many others), yes for live data and codes. Some features need a CAN car (most cars from 2008 on). Heavy-duty J1939 trucks are supported too. See [Choosing an adapter](Choosing-an-Adapter.md#which-cars-need-what).

**Which adapter should I buy?**
See [Choosing an adapter](Choosing-an-Adapter.md#what-to-buy). In short: an OBDLink or vLinker if you want speed and the CAN bus monitor; a decent clone such as the Vgate iCar 2 for basic use.

**Will it work with my XTOOL / Launch / Autel scanner?**
No. Those dongles only talk to their own app and don't speak ELM327. See [Scan tools that won't work](Choosing-an-Adapter.md#scan-tools-that-wont-work).

**Can it damage my car?**
Reading data can't. Clearing codes erases the codes, freeze frame and readiness, which is harmless but means the car must complete its self-tests again before an emissions inspection. Redline doesn't write ECU settings, run actuator tests or reprogram anything.

**Can I leave the adapter plugged in?**
Most adapters draw a little power all the time. For daily driving it's fine; if the car will sit for more than a week or two, unplug it, especially with a cheap clone.

**Can it turn off the check engine light?**
Yes, **Clear codes** on the Diagnose tab. If the fault is still there, the light comes back. Fix the cause first.

**Why don't I see sensor X?**
Your car doesn't report it as a standard PID. It may be available as a [custom PID](Custom-PIDs.md) or on the [CAN bus](CAN-Bus-and-DBC.md).

**Is it on the Play Store or F-Droid?**
Not yet. Install the APK from [GitHub releases](https://github.com/lionblaze55/redline/releases). The app tells you when there's a new version (see [Settings › Updates](Settings-Reference.md#updates)), and updates install over the top and keep your data.

**Can I use my Torque PID files?**
Yes. **More › Custom PIDs › Import CSV** reads Torque-format CSV files. Equations work as they are; entries that reference other sensors or lookup tables are skipped.

**Does it work on iPhone?**
No, it's Android only.

**Why is it called Redline?**
It's named after the top of the rev range, where the interesting numbers are. For a few releases it was called Tinkerdash; the old name and package are retired.
