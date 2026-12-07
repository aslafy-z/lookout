# The stand-in every application of the demo cluster runs: a busybox that listens, holds some
# memory, burns some CPU and writes the log lines of the application its pod is named after.
FROM busybox:1.36
COPY --chmod=755 standin /standin
COPY apps /apps
ENTRYPOINT ["/standin"]
