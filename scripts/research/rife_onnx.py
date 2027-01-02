"""Export the pinned RIFE 4.25 and Lite graphs for ONNX Runtime and SM8850."""

import argparse
from pathlib import Path

import numpy as np
import onnx
from onnx import TensorProto, helper, numpy_helper

from prepare_rife import K4Y, WORK, upstream


def export(width, height, motion, version='4.25-lite'):
    base = f'models/rife-v{version}/flownet'
    layers = upstream(K4Y, base + '.param').read_text().splitlines()[2:]
    nodes, weights = [], []

    def constant(name, value, dtype=np.float32):
        weights.append(numpy_helper.from_array(np.asarray(value, dtype=dtype), name))
        return name

    def emit(op, inputs, output, **attrs):
        nodes.append(helper.make_node(op, inputs, [output], name=op + '_' + output, **attrs))
        return output

    def tensor(name, channels):
        return helper.make_tensor_value_info(name, TensorProto.FLOAT, [1, channels, height, width])

    horizontal, vertical = np.meshgrid(np.linspace(-1, 1, width), np.linspace(-1, 1, height))
    grid = constant('grid', np.stack((horizontal, vertical), axis=-1)[None])
    norm = constant('norm', [2 / (width - 1), 2 / (height - 1)])
    axis = constant('channel', [1], np.int64)
    aliases = {}
    with upstream(K4Y, base + '.bin').open('rb') as binary:
        for line in layers:
            kind, name, count, size, *fields = line.split()
            if kind == 'Input':
                continue
            inputs = [aliases.get(x, x) for x in fields[:int(count)]]
            end = int(count) + int(size)
            outputs = fields[int(count):end]
            output = outputs[0]
            params = dict(option.split('=') for option in fields[end:])
            if kind == 'Split':
                aliases.update(dict.fromkeys(outputs, inputs[0]))
            elif kind == 'Slice':
                parts = constant(name + '.sizes', [4, 1, 8], np.int64)
                nodes.append(helper.make_node('Split', [inputs[0], parts], outputs, name=name, axis=1))
            elif kind == 'MemoryData':
                constant(output, np.fromfile(binary, '<f4', int(params['2'])).reshape(1, -1, 1, 1))
            elif kind in ('Convolution', 'Deconvolution'):
                channels, kernel = int(params['0']), int(params['1'])
                if binary.read(4) != b'\x47\x6b\x30\x01':
                    raise ValueError(f'Expected FP16 weights at {name}')
                data = np.fromfile(binary, '<f2', int(params['6'])).reshape(channels, -1, kernel, kernel)
                deconv = kind == 'Deconvolution'
                inputs.append(constant(name + '.weight', data.swapaxes(0, 1) if deconv else data))
                inputs.append(constant(name + '.bias', np.fromfile(binary, '<f4', channels)))
                fused = params.get('9') == '2'
                result = emit('ConvTranspose' if deconv else 'Conv', inputs, name if fused else output,
                              kernel_shape=[kernel] * 2, strides=[int(params.get('3', 1))] * 2, pads=[1] * 4)
                if fused:
                    emit('LeakyRelu', [result], output, alpha=0.2)
            elif kind == 'ReLU':
                emit('LeakyRelu', inputs, output, alpha=float(params['0']))
            elif kind == 'BinaryOp':
                if len(inputs) == 1:
                    inputs.append(constant(name + '.scalar', [float(params.get('2', 0))]))
                op = params.get('0', '0')
                if op == '7':
                    inputs.reverse()
                emit({'0': 'Add', '2': 'Mul', '3': 'Div', '7': 'Sub'}[op], inputs, output)
            elif kind == 'Eltwise':
                factor = constant(name + '.scale', [float(params['-23301'].split(',')[-1])])
                delta = emit('Mul', [inputs[1], factor], name + '.delta')
                emit('Add', [inputs[0], delta], output)
            elif kind == 'Crop':
                for key in ('-23309', '-23310'):
                    inputs.append(constant(name + key, [int(params[key].split(',')[1])], np.int64))
                emit('Slice', [*inputs, axis], output)
            elif kind == 'Concat':
                emit('Concat', inputs, output, axis=1)
            elif kind == 'Interp':
                scale = float(params.get('1', 1))
                scales = constant(name + '.scale', [1, 1, scale, scale])
                emit('Resize', [*inputs, '', scales], output, mode='linear', coordinate_transformation_mode='half_pixel')
            elif kind == 'PixelShuffle':
                emit('DepthToSpace', inputs, output, blocksize=2, mode='CRD')
            elif kind == 'rife.Warp':
                flow = emit('Transpose', [inputs[1]], name + '.xy', perm=[0, 2, 3, 1])
                delta = emit('Mul', [flow, norm], name + '.delta')
                coords = emit('Add', [grid, delta], name + '.coords')
                emit('GridSample', [inputs[0], coords], output, align_corners=1, mode='bilinear', padding_mode='border')
            elif kind == 'Sigmoid':
                emit('Sigmoid', inputs, output)
            else:
                raise ValueError(line)

    inputs = [tensor('in0', 3), tensor('in1', 3), tensor('in2', 1)]
    graph = helper.make_graph(nodes, f'rife-v{version}', inputs, [tensor('out0', 3)], weights)
    model = helper.make_model(graph, ir_version=9, opset_imports=[helper.make_opsetid('', 17)])
    model = onnx.shape_inference.infer_shapes(model, strict_mode=True)
    if motion:
        outputs = ['460', '464'] if version == '4.25' else ['714', '727']
        model = onnx.utils.Extractor(model).extract_model(['in0', 'in1', 'in2'], outputs)
    onnx.checker.check_model(model)
    return model


def compile_htp(path, shared=False):
    import onnxruntime as ort
    import onnxruntime_qnn as qnn

    if not any(device.ep_name == qnn.EP_NAME for device in ort.get_ep_devices()):
        ort.register_execution_provider_library(qnn.EP_NAME, qnn.get_library_path())
    devices = [device for device in ort.get_ep_devices() if device.ep_name == qnn.EP_NAME]
    options = ort.SessionOptions()
    options.add_session_config_entry('session.disable_cpu_ep_fallback', '1')
    options.add_provider_for_devices(devices, {
        'backend_path': qnn.get_qnn_htp_path(), 'soc_model': '87', 'htp_arch': '81', 'vtcm_mb': '8',
        'enable_htp_fp16_precision': '1', 'offload_graph_io_quantization': '0',
        'enable_htp_shared_memory_allocator': '1' if shared else '0',
        'htp_graph_finalization_optimization_mode': '3' if shared else '0',
    })
    compiler = ort.ModelCompiler(options, path, embed_compiled_data_into_model=True,
                                 graph_optimization_level=ort.GraphOptimizationLevel.ORT_ENABLE_BASIC)
    compiled = onnx.load_from_string(compiler.compile_to_bytes())
    ops = [node.op_type for node in compiled.graph.node]
    if ops != ['EPContext']:
        raise ValueError(f'Expected a single QNN partition, got {ops}')
    if shared:
        return next(attr.s for attr in compiled.graph.node[0].attribute if attr.name == 'ep_cache_context')
    target = path.with_suffix('.sm8850.onnx')
    onnx.save(compiled, target)
    print(target)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('width', type=int)
    parser.add_argument('height', type=int)
    parser.add_argument('--motion', action='store_true', help='output flow and mask for original-resolution composition')
    parser.add_argument('--qnn', action='store_true', help='also compile a standalone FP16 HTP context for SM8850')
    args = parser.parse_args()
    width, height = ((value + 127) // 128 * 128 for value in (args.width, args.height))
    mode = 'motion' if args.motion else 'full'
    path = WORK / 'onnx' / f'rife-4.25-lite-{mode}-{width}x{height}.onnx'
    path.parent.mkdir(parents=True, exist_ok=True)
    onnx.save(export(width, height, args.motion), path)
    print(path)
    if args.qnn:
        compile_htp(path)


if __name__ == '__main__':
    main()
