"""Runs pyatv's fake Apple TV for FakeAppleTvIntegrationTest. Usage: python fake_atv.py /path/to/pyatv-source"""
import asyncio, sys, logging, json
sys.path.insert(0, sys.argv[1])  # unpacked pyatv source tree (needs its tests/ folder)
from tests.fake_device.companion import FakeCompanionState, FakeCompanionServiceFactory, FakeCompanionUseCases
logging.basicConfig(level=logging.INFO, format="%(levelname)s %(name)s %(message)s")

async def main():
    state = FakeCompanionState()
    uc = FakeCompanionUseCases(state)
    uc.set_installed_apps({"com.netflix.Netflix": "Netflix", "com.wbd.stream": "HBO Max"})
    loop = asyncio.get_event_loop()
    f = FakeCompanionServiceFactory(state, None, loop)
    await f.start(False)
    print("PORT", f.port, flush=True)
    last = None
    while True:
        await asyncio.sleep(0.2)
        snap = dict(paired=state.has_paired, button=state.latest_button, app=state.active_app,
                    url=state.open_url, powered=state.powered_on)
        if snap != last:
            print("STATE", json.dumps(snap, default=str), flush=True); last = snap
asyncio.run(main())
