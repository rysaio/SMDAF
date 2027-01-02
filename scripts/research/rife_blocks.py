"""Split the pinned 4.25 network at its native scales for Adreno / Hexagon."""

import argparse
from pathlib import Path
import shutil
import tarfile
import urllib.request

import numpy as np
import onnx
from onnx import TensorProto, helper, numpy_helper

from rife_onnx import WORK, compile_htp, export

BUNDLE = WORK / 'htp81'
QAIRT = '2a0fe5238f8d4ed46dba30668e9bdbc6e808c1d8'


def fuse_refinement(graph):
    """Fold each scaled residual into its 3x3 convolution and unpack all 16 phases at once."""
    tensors = {v.name: v for v in graph.initializer}

    def array(name):
        return numpy_helper.to_array(tensors[name])

    def replace(name, data):
        tensors[name].CopyFrom(numpy_helper.from_array(data, name))

    nodes = list(graph.node)
    for i, mul in enumerate(nodes):
        if mul.op_type != 'Mul':
            continue
        conv, add = nodes[i - 1], nodes[i + 1]
        assert conv.op_type == 'Conv' and add.op_type == 'Add' and conv.input[0] == add.input[1]
        gain = array(mul.input[1]).reshape(-1)
        weights = array(conv.input[1]) * gain[:, None, None, None]
        channels = np.arange(len(gain))
        weights[channels, channels, 1, 1] += 1
        replace(conv.input[1], weights)
        replace(conv.input[2], array(conv.input[2]) * gain)
        conv.output[0] = add.output[0]
        graph.node.remove(mul)
        graph.node.remove(add)
        graph.initializer.remove(tensors[mul.input[1]])

    deconv, shuffle = nodes[-2:]
    assert deconv.op_type == 'ConvTranspose' and shuffle.op_type == 'DepthToSpace'
    _, weight, bias = deconv.input
    kernel = array(weight)
    inputs, outputs = kernel.shape[:2]
    phases = np.zeros((2, 2, outputs, inputs, 3, 3), np.float32)
    for y in range(4):
        for x in range(4):
            phases[(y-1) % 2, (x-1) % 2, :, :, 1-(y-1)//2, 1-(x-1)//2] = kernel[:, :, y, x].T
    order = phases.reshape(2, 2, -1, 2, 2, inputs, 3, 3).transpose(0, 3, 1, 4, 2, 5, 6, 7)
    replace(weight, order.reshape(-1, inputs, 3, 3))
    replace(bias, np.tile(array(bias), (2, 2, 1)).reshape(2, 2, -1, 2, 2).transpose(0, 3, 1, 4, 2).flatten())
    deconv.CopyFrom(helper.make_node('Conv', deconv.input, deconv.output, name='phases', pads=[1]*4))
    shuffle.CopyFrom(helper.make_node('DepthToSpace', shuffle.input, shuffle.output, name='unpack',
                                      mode='DCR', blocksize=4))
    del graph.value_info[:]


def headers(repo, ref, folder, target):
    # The Qualcomm archive also contains unrelated runtimes after qnn-api/.
    url = f'https://codeload.github.com/{repo}/tar.gz/{ref}'
    with urllib.request.urlopen(url, timeout=90) as response, tarfile.open(fileobj=response, mode='r|gz') as archive:
        found = False
        for entry in archive:
            name = entry.name.partition('/')[2]
            if not name.startswith(folder + '/'):
                if found:
                    break
                continue
            if entry.isfile() and name.endswith('.h'):
                found = True
                path = target / Path(name).relative_to(folder)
                path.parent.mkdir(parents=True, exist_ok=True)
                with archive.extractfile(entry) as src, path.open('wb') as dst:
                    shutil.copyfileobj(src, dst)
    if not found:
        raise ValueError(f'Missing {folder} in {repo}')


def block(extractor, start, end, name):
    model = extractor.extract_model([start], [end])
    graph = model.graph
    graph.name = name
    # The last refinement uses only four motion channels and one mask logit.
    if name == 'block4':
        deconv = graph.node[-2]
        for weight in graph.initializer:
            if weight.name in deconv.input[1:]:
                data = numpy_helper.to_array(weight)
                data = data[:, :20] if data.ndim == 4 else data[:20]
                weight.CopyFrom(numpy_helper.from_array(data, weight.name))
        graph.output[0].type.tensor_type.shape.dim[1].dim_value = 5
    if name != 'head':
        fuse_refinement(graph)

    def boundary(info, key):
        n, c, h, w = (d.dim_value for d in info.type.tensor_type.shape.dim)
        info.CopyFrom(helper.make_tensor_value_info(key, TensorProto.FLOAT16, [n, h, w, c]))

    boundary(graph.input[0], 'input')
    boundary(graph.output[0], 'output')
    graph.node.insert(0, helper.make_node('Cast', ['input'], ['rgb'], name='read', to=TensorProto.FLOAT))
    graph.node.insert(1, helper.make_node('Transpose', ['rgb'], [start], name='nchw', perm=[0, 3, 1, 2]))
    graph.node.append(helper.make_node('Transpose', [end], ['nhwc'], name='nhwc', perm=[0, 2, 3, 1]))
    graph.node.append(helper.make_node('Cast', ['nhwc'], ['output'], name='write', to=TensorProto.FLOAT16))
    onnx.checker.check_model(model, full_check=True)
    return model


def compile_blocks(width, height):
    folder = WORK / 'onnx' / f'rife-4.25-blocks-{width}x{height}'
    folder.mkdir(parents=True, exist_ok=True)
    output = BUNDLE / 'models' / f'{width}x{height}'
    output.mkdir(parents=True, exist_ok=True)
    extractor = onnx.utils.Extractor(export(width, height, True, '4.25'))
    for name, start, end in [('head', '27', '45'), ('block0', '52', '112'), ('block1', '138', '198'),
                             ('block2', '225', '285'), ('block3', '312', '372'), ('block4', '396', '456')]:
        path = folder / f'{name}.onnx'
        onnx.save(block(extractor, start, end, name), path)
        binary = compile_htp(path, shared=True)
        (output / f'{name}.bin').write_bytes(binary)
        print(output.name, name, len(binary))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--size', nargs=2, type=int, help='compile only this research resolution')
    args = parser.parse_args()
    if args.size:
        compile_blocks(*((n + 63) // 64 * 64 for n in args.size))
        return
    headers('KhronosGroup/OpenCL-Headers', 'v2025.07.22', 'CL', BUNDLE / 'include/CL')
    headers('qualcomm/geniex-qairt-plugin', QAIRT, 'qnn-api/include', BUNDLE / 'include')
    compile_blocks(1280, 768)
    compile_blocks(1920, 1088)


if __name__ == '__main__':
    main()
