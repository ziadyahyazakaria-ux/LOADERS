# Python runtime assets

`scripts/build-cpython-android.sh` fills this directory. The app unpacks it into
`files/python-runtime/` on first launch.

Expected layout:

```
python/
  lib/
    python312.zip        the standard library, zipped
```

`YtDlpRuntime` sets `PYTHONHOME` to the unpacked directory, so CPython finds
`lib/python312.zip` on its own. Nothing in this directory is executed directly.
