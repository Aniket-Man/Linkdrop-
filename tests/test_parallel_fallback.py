from pathlib import Path
root=Path(__file__).resolve().parents[1]/"app/src/main/java/app/linkdrop"
engine=(root/"Engine.java").read_text()
service=(root/"TransferService.java").read_text()
music=(root/"Music.java").read_text()
assert "while(active.size()<slots())" in service
assert "Math.min(2,slots())" not in service
assert 'getInt("parallel",5)' in service
assert "Semaphore(5,true)" in engine
assert "enter(task,downloads)" in engine and "enter(task,requests)" in engine
assert "audioProcessing.release()" in engine and "lyricsSlots.release()" in service
assert music.index("onFallback.run()")>music.index("if(c!=null&&matches(t,c)")
assert "fallbackSlots.release()" in music
assert "RequestGate.requiresUserRetry(reason)" in service
assert "Transfers.failQueuedForRateLimit(this)" in service
print("Parallel and fallback integration checks passed")
