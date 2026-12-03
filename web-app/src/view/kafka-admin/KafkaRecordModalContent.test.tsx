import {cleanup, render, screen} from '@testing-library/react'
import {afterEach, describe, expect, it} from 'vitest'
import {KafkaRecord} from '../../api'
import {KafkaRecordModalContent} from './KafkaRecordModalContent'

const record: KafkaRecord = {
    partition: 2,
    key: 'record-key',
    value: 'plain payload',
    timestamp: 0,
    offset: 42,
    headers: [{name: 'source', value: 'test'}]
}

describe('KafkaRecordModalContent layout', () => {
    afterEach(cleanup)

    it.each([
        {key: '', expected: ''},
        {key: null, expected: 'NO_KEY'},
        {key: 'record-key', expected: 'record-key'}
    ])('skiller tomme og manglende nøkler i detaljvisningen: $key', ({key, expected}) => {
        // Arrange
        const keyRecord: KafkaRecord = {...record, key}

        // Act
        render(<KafkaRecordModalContent record={keyRecord}/>)

        // Assert
        expect((screen.getByLabelText('Key') as HTMLInputElement).value).toBe(expected)
    })

    it('viser null og tomme headerverdier uten at de blandes sammen', () => {
        // Arrange
        const nullableHeaderRecord: KafkaRecord = {
            ...record,
            headers: [{name: 'nullable', value: null}, {name: 'empty', value: ''}]
        }

        // Act
        render(<KafkaRecordModalContent record={nullableHeaderRecord}/>)

        // Assert
        expect(screen.getByText('Name=nullable Value=null')).toBeTruthy()
        expect(screen.getByText('Name=empty Value=')).toBeTruthy()
    })

    it('renders record metadata, headers, and a text payload', () => {
        render(<KafkaRecordModalContent record={record}/>)

        expect((screen.getByLabelText('Partition') as HTMLInputElement).value).toBe('2')
        expect((screen.getByLabelText('Offset') as HTMLInputElement).value).toBe('42')
        expect((screen.getByLabelText('Key') as HTMLInputElement).value).toBe('record-key')
        expect(screen.getByText('Name=source Value=test')).toBeTruthy()
        expect((screen.getByLabelText('Payload') as HTMLTextAreaElement).value).toBe('plain payload')
    })

    it('renders nothing when no record is selected', () => {
        const {container} = render(<KafkaRecordModalContent record={null}/>)

        expect(container.firstChild).toBeNull()
    })
})

describe('KafkaRecordModalContent payload', () => {
    afterEach(cleanup)

    it.each(['42', '0', '-1', '1.5', 'true', 'false', 'null', '"tekst"', '""', 'plain payload', '', null])(
        'viser primitive og tekstlige payloads som tekst: %s',
        value => {
            // Arrange
            const payloadRecord: KafkaRecord = {...record, value}

            // Act
            render(<KafkaRecordModalContent record={payloadRecord}/>)

            // Assert
            expect((screen.getByLabelText('Payload') as HTMLTextAreaElement).value).toBe(value ?? '')
            expect(screen.queryByText('src property must be a valid json object')).toBeNull()
        }
    )

    it.each([
        '{"id":9007199254740993}',
        '{"id":-9007199254740993}',
        '{"id":9223372036854775807}',
        '{"id":-9223372036854775808}',
        '{"id":9007199254740992}',
        '{"id":-9007199254740992}',
        '{\n  "nested": {"ids": [9007199254740993, null]}\n}',
        '[{"id":9007199254740993}]'
    ])('viser original JSON-tekst for usikre heltall: %s', value => {
        // Arrange
        const payloadRecord: KafkaRecord = {...record, value}

        // Act
        const {container} = render(<KafkaRecordModalContent record={payloadRecord}/>)

        // Assert
        expect((screen.getByLabelText('Payload') as HTMLTextAreaElement).value).toBe(value)
        expect(container.querySelector('.react-json-view')).toBeNull()
    })

    it.each([
        '{"answer":42}',
        '[42]',
        '{}',
        '[]',
        '{"id":9007199254740991}',
        '{"id":-9007199254740991}',
        '{"id":"9007199254740993"}',
        '{"ratio":1.5}'
    ])('beholder JSON-visningen for objekter og arrayer: %s', value => {
        // Arrange
        const payloadRecord: KafkaRecord = {...record, value}

        // Act
        const {container} = render(<KafkaRecordModalContent record={payloadRecord}/>)

        // Assert
        expect(screen.queryByLabelText('Payload')).toBeNull()
        expect(container.querySelector('.react-json-view')).not.toBeNull()
        expect(screen.queryByText('src property must be a valid json object')).toBeNull()
    })
})
