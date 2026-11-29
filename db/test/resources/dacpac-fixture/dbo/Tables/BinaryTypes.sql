CREATE TABLE [dbo].[BinaryTypes] (
    [BinaryCol]           BINARY (16)       NOT NULL,
    [VarBinaryCol]        VARBINARY (50)    NOT NULL,
    [VarBinaryMaxCol]     VARBINARY (MAX)   NOT NULL,
    [ImageCol]            IMAGE             NOT NULL,
    [UniqueIdentifierCol] UNIQUEIDENTIFIER  NOT NULL,
    [RowVersionCol]       ROWVERSION        NOT NULL
);
