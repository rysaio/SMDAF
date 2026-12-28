"""InterpAny IFRNet and RIFE midpoint inference and fixed-shape ONNX verification."""

import importlib
import sys

import numpy as np
import torch

from prepare_rife import WORK, fetch


CACHE = WORK / 'interpany'
REVISION = '0422f14df7d566a4716642e41c317daa83abe9f7'
sys.path.insert(0, str(CACHE / REVISION))
MODELS = {
    'D': ('SDI-IFRNet', '1zYgiJ5yZont9RFhB8qVEsh5VDLi4D1Rc'),
    'DR': ('SDI-R-IFRNet', '1L0Lv-Hy6TzZUCBJH1MkD5EvgSn_7h7MF'),
}
RIFE_MODELS = {
    'D-RIFE': '1327LBKmq52o6ToHUbsY03wipWqbHiBmF',
    'DR-RIFE': '1YXVGtk_ngoesnjU1nHt8Q0T8R5iHlSKq',
    'D-RIFE-pro': '1Y4PG_uGQ4UWdXMDVtNby-ySefGYb0J6o',
    'DR-RIFE-pro': '18g439FPWQjcP88BNOOX2DsZHcu-7M5LI',
    'D-RIFE-vgg': '1ERYmNzpGLdxhI5tMNipnjoDxfnj01f_2',
    'DR-RIFE-vgg': '1G6LhQAlve3HWILkXr1J1oNGvG4zNcwO8',
}


class Midpoint(torch.nn.Module):
    def __init__(self, variant):
        super().__init__()
        network, checkpoint = MODELS[variant]
        base = f'https://raw.githubusercontent.com/zzh-tech/InterpAny-Clearer/{REVISION}/models/DI-AMT-and-IFRNet'
        for source in ('networks/blocks/ifrnet.py', 'utils/flow_utils.py', 'utils/utils.py', f'networks/{network}.py'):
            fetch(f'{base}/{source}', CACHE / REVISION / source)
        self.model = importlib.import_module('networks.' + network).Model()
        weights = fetch(f'https://drive.usercontent.google.com/download?id={checkpoint}&export=download&confirm=t',
                        CACHE / f'{variant}-IFRNet.pth')
        with torch.serialization.safe_globals([(np._core.multiarray.scalar, 'numpy.core.multiarray.scalar'),
                                               np.dtype, np.dtypes.Float64DType, np.dtypes.Float32DType]):
            state = torch.load(weights, map_location='cpu', weights_only=True)
        self.model.load_state_dict(state['state_dict'])
        self.recurrent = variant == 'DR'

    def forward(self, first, last):
        half = torch.full_like(first[:, :1], 0.5)
        if not self.recurrent:
            return self.model(first, last, half, eval=True)['imgt_pred']
        quarter = half / 2
        reference = self.model(first, last, first, quarter, torch.zeros_like(half), eval=True)['imgt_pred']
        return self.model(first, last, reference, half, quarter, eval=True)['imgt_pred']


class RifeMidpoint(torch.nn.Module):
    def __init__(self, variant):
        super().__init__()
        self.recurrent = variant.startswith('DR-')
        network = 'IFNet_sdi_recur' if self.recurrent else 'IFNet_sdi'
        base = f'https://raw.githubusercontent.com/zzh-tech/InterpAny-Clearer/{REVISION}/models/DI-RIFE/model'
        for source in ('warplayer.py', 'refine.py', f'{network}.py'):
            fetch(f'{base}/{source}', CACHE / REVISION / 'model' / source)
        self.model = importlib.import_module('model.' + network).IFNet_sdi()
        checkpoint = RIFE_MODELS[variant]
        weights = fetch(f'https://drive.usercontent.google.com/download?id={checkpoint}&export=download&confirm=t',
                        CACHE / f'{variant}.pkl')
        state = torch.load(weights, map_location='cpu', weights_only=True)['model']
        self.model.load_state_dict({key.removeprefix('module.'): value for key, value in state.items()})

    def forward(self, first, last):
        images = torch.cat((first, last), 1)
        half = torch.full_like(first[:, :1], 0.5)
        if self.recurrent:
            quarter = half / 2
            initial = torch.cat((quarter, torch.zeros_like(half), first), 1)
            reference = self.model(images, sdi_map=initial)[2][2]
            half = torch.cat((half, quarter, reference), 1)
        return self.model(images, sdi_map=half)[2][2]


def verify_onnx(path, model, inputs, expected):
    import onnxruntime as ort

    torch.onnx.export(model, inputs, path, dynamo=False, opset_version=17,
                      input_names=['first', 'last'], output_names=['middle'])
    session = ort.InferenceSession(str(path), providers=['CPUExecutionProvider'])
    actual, = session.run(None, {key: frame.cpu().numpy() for key, frame in zip(('first', 'last'), inputs)})
    error = np.abs(actual - expected.cpu().numpy()) * 255
    print(f'{path.name}: ONNX vs PyTorch mean={error.mean():.5f}, max={error.max():.4f}/255')
    assert error.max() < 1, path


@torch.no_grad()
def predict(models, first, last, export=False):
    device = next(next(iter(models.values())).parameters()).device
    frames = torch.from_numpy(np.stack((first, last))).to(device).permute(0, 3, 1, 2) / 255
    height, width = first.shape[:2]
    if MODELS.keys() & models.keys():
        from utils.utils import InputPadder
        padder = InputPadder(frames.shape, 16)
        ifr_inputs = padder.pad(frames).chunk(2)
    if RIFE_MODELS.keys() & models.keys():
        rife_inputs = torch.nn.functional.pad(frames, (0, -width % 32, 0, -height % 32)).chunk(2)
    results = {}
    for name, model in models.items():
        rife = name in RIFE_MODELS
        inputs = rife_inputs if rife else ifr_inputs
        output = model(*inputs)
        if export:
            label = name if rife else name + '-IFRNet'
            rows, cols = output.shape[-2:]
            verify_onnx(CACHE / f'{label}-{cols}x{rows}.onnx', model, inputs, output)
        output = output[:, :, :height, :width] if rife else padder.unpad(output)
        results[name] = (output[0].permute(1, 2, 0).cpu().numpy() * 255).astype(np.uint8)
    return results
