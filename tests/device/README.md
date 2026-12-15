# Fire TV memory soak

Install the candidate, open the launcher and let Gallery advance normally. Capture a baseline after startup and compare steady-state samples with the same PID and display state. The sampler exits after 24 hours of device uptime. It runs on the TV, without a connected Mac. A reboot stops the sampler.

For a mixed-use run, use apps and put the TV in standby as usual. The sampler does not keep the display on. Deep sleep can delay the next reading until wake. Report the elapsed observation window separately from foreground samples. A 24-hour window with standby does not establish 24 hours of continuous rendering. Run screen recording separately from performance benchmarks and flag any recording intervals in the log analysis.

```sh
adb push tests/device/soak.sh /data/local/tmp/qp-soak.sh
adb shell 'nohup setsid sh /data/local/tmp/qp-soak.sh >/data/local/tmp/qp-soak.csv 2>/data/local/tmp/qp-soak.err </dev/null &'
adb shell cat /data/local/tmp/qp-soak.csv
```

The graphics_kib column records the Graphics line from Android meminfo in KiB. Graphics contributes to total PSS. Leave missing readings blank. Use separate output paths for each build.

Pull the CSV after eight hours and again at 24 hours. Report gaps, missing PIDs, transitions to background, sleep and process changes separately. The first two samples are ten seconds apart. Later samples are five minutes apart plus collection time. Compare median PSS in the first and last full hours and inspect the peak. Sampling misses short spikes. A flat series alone cannot rule out leaks.
